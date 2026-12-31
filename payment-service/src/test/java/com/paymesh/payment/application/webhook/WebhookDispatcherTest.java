package com.paymesh.payment.application.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.ScriptedWebhookSender;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.StubWebhooks;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.PaymentService;
import com.paymesh.payment.application.RefundCommand;
import com.paymesh.payment.application.RefundService;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.webhook.SendOutcome;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import com.paymesh.payment.domain.webhook.WebhookRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The worker is run by hand with time passed in. Each test has its own merchant and its own endpoint URLs, and the
 * queue is emptied first: the database is shared, and the worker claims every due delivery in it.
 */
@Import({StubProviders.class, StubWebhooks.class})
class WebhookDispatcherTest extends PostgresTestSupport {

    @Autowired
    private PaymentService payments;

    @Autowired
    private RefundService refunds;

    @Autowired
    private WebhookEndpointService endpointService;

    @Autowired
    private WebhookDispatcher dispatcher;

    @Autowired
    private ScriptedWebhookSender sender;

    @Autowired
    private SwitchableProviderSelector directory;

    @Autowired
    private JdbcClient jdbc;

    private final String merchant = "m-" + UUID.randomUUID();
    private final ScriptedProvider psp = ScriptedProvider.returning(
                    "psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Approved("charge-ref"))
            .refundingWith(new RefundOutcome.Refunded("refund-ref"));

    private record Registered(UUID id, String url, String secret) {}

    @BeforeEach
    void setUp() {
        directory.use(psp);
        sender.reset();
        Instant farAhead = Instant.now().plus(Duration.ofDays(3));
        for (int guard = 0; guard < 500 && dispatcher.runOnce(farAhead) > 0; guard++) {
            // The default answer is Delivered, so every leftover delivery from another test is sent and settled.
        }
        sender.reset();
    }

    private Registered endpoint() {
        String url = "http://127.0.0.1:9/" + UUID.randomUUID();
        CreatedEndpoint created = endpointService.create(new CreateEndpointCommand(merchant, url, Set.of()));
        return new Registered(created.endpoint().id(), url, created.secret());
    }

    private Payment pay() {
        return payments.create(new CreatePaymentCommand("key-" + UUID.randomUUID(), merchant, Money.ofPaise(49_900), PaymentMethod.UPI))
                .view().payment();
    }

    private void refund(Payment payment, long paise) {
        refunds.create(new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), merchant, Money.ofPaise(paise)));
    }

    private List<Map<String, Object>> rows(UUID endpointId) {
        return jdbc.sql("""
                        SELECT status, attempts, last_status_code, last_error
                          FROM webhook_deliveries WHERE endpoint_id = :id ORDER BY id
                        """)
                .param("id", endpointId).query().listOfRows();
    }

    private static List<String> signatures(WebhookRequest request) {
        return Arrays.stream(request.signatureHeader().split(",")).filter(part -> part.startsWith("v1="))
                .map(part -> part.substring(3)).toList();
    }

    /** A merchant's own check, from the documentation: HMAC-SHA256 of "timestamp.body" with the secret. */
    private static boolean verifies(String secret, WebhookRequest request) throws Exception {
        long timestamp = Long.parseLong(Arrays.stream(request.signatureHeader().split(","))
                .filter(part -> part.startsWith("t=")).findFirst().orElseThrow().substring(2));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = HexFormat.of().formatHex(mac.doFinal((timestamp + "." + request.body()).getBytes(StandardCharsets.UTF_8)));
        return signatures(request).contains(expected);
    }

    private static Instant hoursFromNow(long hours) {
        return Instant.now().plus(Duration.ofHours(hours));
    }

    @Test
    void sendsAValidlySignedEventAndMarksItDelivered() throws Exception {
        Registered endpoint = endpoint();
        Payment payment = pay();

        dispatcher.runOnce();

        assertThat(sender.requestsTo(endpoint.url())).singleElement().satisfies(request -> {
            assertThat(request.type()).isEqualTo(WebhookEventType.PAYMENT_SUCCEEDED);
            assertThat(request.attempt()).isEqualTo(1);
            assertThat(request.body()).contains(payment.id().toString());
            assertThat(signatures(request)).hasSize(1);
            try {
                assertThat(verifies(endpoint.secret(), request)).isTrue();
                assertThat(verifies("not-the-secret", request)).isFalse();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        assertThat(rows(endpoint.id())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("status", "DELIVERED").containsEntry("last_status_code", 200));
    }

    @Test
    void aFailureIsRetriedAfterABackoffAndKeepsTheStatusCode() {
        Registered endpoint = endpoint();
        sender.behave(request -> new SendOutcome.Failed(503, "HTTP 503"));
        pay();
        Instant t0 = Instant.now();

        dispatcher.runOnce(t0);

        assertThat(rows(endpoint.id())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("status", "PENDING").containsEntry("attempts", 1)
                .containsEntry("last_status_code", 503).containsEntry("last_error", "HTTP 503"));

        dispatcher.runOnce(t0); // the backoff has not elapsed, so it is not due
        assertThat(sender.requestsTo(endpoint.url())).hasSize(1);

        sender.behave(request -> new SendOutcome.Delivered(200));
        dispatcher.runOnce(t0.plus(Duration.ofHours(1)));

        assertThat(sender.requestsTo(endpoint.url())).hasSize(2);
        assertThat(sender.requestsTo(endpoint.url()).get(1).attempt()).isEqualTo(2);
        assertThat(rows(endpoint.id())).singleElement().satisfies(row -> assertThat(row).containsEntry("status", "DELIVERED"));
    }

    @Test
    void noAnswerAtAllIsRetriedToo() {
        Registered endpoint = endpoint();
        sender.behave(request -> new SendOutcome.Failed(null, "timed out"));
        pay();

        dispatcher.runOnce();

        assertThat(rows(endpoint.id())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("status", "PENDING").containsEntry("last_error", "timed out")
                .containsEntry("last_status_code", null));
    }

    @Test
    void aSenderThatThrowsIsRetriedAsAnOrdinaryFailure() {
        Registered endpoint = endpoint();
        sender.behave(request -> {
            throw new IllegalStateException("boom");
        });
        pay();

        dispatcher.runOnce();

        assertThat(rows(endpoint.id())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("status", "PENDING").containsEntry("last_error", "unexpected error: IllegalStateException"));
    }

    @Test
    void aPaymentsEventsGoOutOneAtATimeInOrderEvenWhenTheFirstFails() {
        Registered endpoint = endpoint();
        Payment payment = pay();
        refund(payment, 1_000);
        refund(payment, 2_000);
        AtomicInteger calls = new AtomicInteger();
        sender.behave(request -> calls.incrementAndGet() == 1 ? new SendOutcome.Failed(500, "HTTP 500") : new SendOutcome.Delivered(200));
        Instant t0 = Instant.now();

        dispatcher.runOnce(t0);
        dispatcher.runOnce(t0); // the first is still backing off, so neither of the others may overtake it
        assertThat(sender.requestsTo(endpoint.url())).extracting(WebhookRequest::type).containsExactly(WebhookEventType.PAYMENT_SUCCEEDED);

        Instant later = t0.plus(Duration.ofHours(1));
        dispatcher.runOnce(later);
        dispatcher.runOnce(later);
        dispatcher.runOnce(later);

        assertThat(sender.requestsTo(endpoint.url())).extracting(WebhookRequest::type).containsExactly(
                WebhookEventType.PAYMENT_SUCCEEDED, WebhookEventType.PAYMENT_SUCCEEDED,
                WebhookEventType.REFUND_SUCCEEDED, WebhookEventType.REFUND_SUCCEEDED);
        assertThat(rows(endpoint.id())).extracting(row -> row.get("status")).containsOnly("DELIVERED");
    }

    @Test
    void aDeliveryThatNeverSucceedsGivesUpAndReleasesTheNextEvent() {
        Registered endpoint = endpoint();
        Payment payment = pay();
        refund(payment, 1_000);
        sender.behave(request -> request.type() == WebhookEventType.PAYMENT_SUCCEEDED
                ? new SendOutcome.Failed(500, "HTTP 500")
                : new SendOutcome.Delivered(200));
        dispatcher.runOnce();
        assertThat(rows(endpoint.id())).extracting(row -> row.get("status")).containsExactly("PENDING", "PENDING");

        Instant afterTheDeadline = hoursFromNow(25);
        dispatcher.runOnce(afterTheDeadline); // the first gives up
        assertThat(rows(endpoint.id())).extracting(row -> row.get("status")).containsExactly("DEAD", "PENDING");

        dispatcher.runOnce(afterTheDeadline); // now the refund event is free to go
        assertThat(rows(endpoint.id())).extracting(row -> row.get("status")).containsExactly("DEAD", "DELIVERED");
    }

    @Test
    void oneFailingEndpointDoesNotHoldUpAnother() {
        Registered broken = endpoint();
        Registered healthy = endpoint();
        sender.behave(request -> request.url().equals(broken.url()) ? new SendOutcome.Failed(500, "HTTP 500") : new SendOutcome.Delivered(200));
        pay();

        dispatcher.runOnce();

        assertThat(rows(broken.id())).singleElement().satisfies(row -> assertThat(row).containsEntry("status", "PENDING"));
        assertThat(rows(healthy.id())).singleElement().satisfies(row -> assertThat(row).containsEntry("status", "DELIVERED"));
    }

    @Test
    void oneFailingPaymentDoesNotHoldUpAnother() {
        Registered endpoint = endpoint();
        Payment stuck = pay();
        Payment fine = pay();
        sender.behave(request -> request.body().contains(stuck.id().toString())
                ? new SendOutcome.Failed(500, "HTTP 500")
                : new SendOutcome.Delivered(200));

        dispatcher.runOnce();

        assertThat(rows(endpoint.id())).extracting(row -> row.get("status")).containsExactly("PENDING", "DELIVERED");
        assertThat(fine.id()).isNotEqualTo(stuck.id());
    }

    @Test
    void aDisabledEndpointIsNotCalledUntilItIsEnabledAgain() {
        Registered endpoint = endpoint();
        endpointService.setEnabled(endpoint.id(), merchant, false);
        UUID enabledOne = endpoint().id(); // another endpoint, so the merchant still has someone to notify
        pay();

        dispatcher.runOnce();
        assertThat(sender.requestsTo(endpoint.url())).isEmpty();
        assertThat(rows(endpoint.id())).isEmpty(); // nothing was queued for it while it was disabled
        assertThat(rows(enabledOne)).hasSize(1);
    }

    @Test
    void duringARotationBothSecretsSignAndAfterTheOverlapOnlyTheNewOneDoes() throws Exception {
        Registered endpoint = endpoint();
        CreatedEndpoint rotated = endpointService.rotateSecret(endpoint.id(), merchant, Duration.ofHours(2));
        pay();

        dispatcher.runOnce();

        WebhookRequest during = sender.requestsTo(endpoint.url()).get(0);
        assertThat(signatures(during)).hasSize(2);
        assertThat(verifies(rotated.secret(), during)).isTrue();
        assertThat(verifies(endpoint.secret(), during)).isTrue(); // a merchant still on the old secret keeps working

        pay();
        dispatcher.runOnce(hoursFromNow(3));

        WebhookRequest after = sender.requestsTo(endpoint.url()).get(1);
        assertThat(signatures(after)).hasSize(1);
        assertThat(verifies(rotated.secret(), after)).isTrue();
        assertThat(verifies(endpoint.secret(), after)).isFalse();
    }

    @Test
    void aSecretThatCannotBeDecryptedIsNotSentAndIsRetriedLater() {
        Registered endpoint = endpoint();
        jdbc.sql("UPDATE webhook_endpoints SET secret_ciphertext = 'AAAAAAAAAAAAAAAAAAAAAAAAAAAA' WHERE id = :id")
                .param("id", endpoint.id()).update();
        pay();

        dispatcher.runOnce();

        assertThat(sender.requestsTo(endpoint.url())).isEmpty();
        assertThat(rows(endpoint.id())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("status", "PENDING").containsEntry("last_error", "cannot decrypt the signing secret"));
    }

    @Test
    void noMoreThanTheConfiguredNumberOfRequestsGoToOneEndpointAtOnce() {
        Registered endpoint = endpoint();
        for (int i = 0; i < 12; i++) {
            pay(); // twelve payments, so twelve independent deliveries to one endpoint
        }
        sender.delayEachCallBy(60);

        dispatcher.runOnce();

        assertThat(rows(endpoint.id())).hasSize(12).extracting(row -> row.get("status")).containsOnly("DELIVERED");
        assertThat(sender.peakConcurrency(endpoint.url())).isBetween(2, 3); // the cap in tests is 3
    }

    @Test
    void anEventTwoEndpointsSubscribeToIsSentToBothWithTheSameBody() {
        Registered first = endpoint();
        Registered second = endpoint();
        pay();

        dispatcher.runOnce();

        WebhookRequest toFirst = sender.requestsTo(first.url()).get(0);
        WebhookRequest toSecond = sender.requestsTo(second.url()).get(0);
        assertThat(toFirst.body()).isEqualTo(toSecond.body());
        assertThat(toFirst.eventId()).isEqualTo(toSecond.eventId());
    }
}