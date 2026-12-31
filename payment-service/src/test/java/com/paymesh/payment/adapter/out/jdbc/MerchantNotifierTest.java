package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.MerchantNotifier;
import com.paymesh.payment.application.PaymentService;
import com.paymesh.payment.application.RefundCommand;
import com.paymesh.payment.application.RefundService;
import com.paymesh.payment.application.webhook.CreateEndpointCommand;
import com.paymesh.payment.application.webhook.WebhookEndpointService;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.RefundOutcome;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Each test has its own merchant, so endpoints and events from other tests can never be in play. */
@Import(StubProviders.class)
class MerchantNotifierTest extends PostgresTestSupport {

    @Autowired
    private PaymentService payments;

    @Autowired
    private RefundService refunds;

    @Autowired
    private WebhookEndpointService endpoints;

    @Autowired
    private MerchantNotifier notifier;

    @Autowired
    private SwitchableProviderSelector directory;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private Clock clock;

    private final String merchant = "m-" + UUID.randomUUID();
    private final ScriptedProvider psp = ScriptedProvider.returning(
                    "psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Approved("charge-ref"))
            .refundingWith(new RefundOutcome.Refunded("refund-ref"));

    @BeforeEach
    void usePsp() {
        directory.use(psp);
    }

    private UUID endpoint(String path, String... eventTypes) {
        return endpoints.create(new CreateEndpointCommand(merchant, "http://127.0.0.1:9/" + path, Set.of(eventTypes)))
                .endpoint().id();
    }

    private Payment pay() {
        return payments.create(new CreatePaymentCommand("key-" + UUID.randomUUID(), merchant, Money.ofPaise(49_900), PaymentMethod.UPI))
                .view().payment();
    }

    private List<Map<String, Object>> deliveriesFor(UUID paymentId) {
        return jdbc.sql("""
                        SELECT d.id, d.endpoint_id, d.status, e.type, e.payload
                          FROM webhook_deliveries d JOIN webhook_events e ON e.id = d.event_id
                         WHERE d.payment_id = :id ORDER BY d.id
                        """)
                .param("id", paymentId)
                .query()
                .listOfRows();
    }

    private long eventsFor(UUID paymentId) {
        return jdbc.sql("SELECT count(*) FROM webhook_events WHERE payment_id = :id").param("id", paymentId).query(Long.class).single();
    }

    @Test
    void aSucceededPaymentIsAnnouncedToASubscribedEndpoint() {
        endpoint("hook");

        Payment payment = pay();

        List<Map<String, Object>> deliveries = deliveriesFor(payment.id());
        assertThat(deliveries).hasSize(1);
        assertThat(deliveries.get(0)).containsEntry("type", "payment.succeeded").containsEntry("status", "PENDING");
        String payload = (String) deliveries.get(0).get("payload");
        assertThat((String) JsonPath.read(payload, "$.type")).isEqualTo("payment.succeeded");
        assertThat((Integer) JsonPath.read(payload, "$.version")).isEqualTo(1);
        assertThat((String) JsonPath.read(payload, "$.data.id")).isEqualTo(payment.id().toString());
        assertThat((String) JsonPath.read(payload, "$.data.status")).isEqualTo("SUCCEEDED");
        assertThat((Integer) JsonPath.read(payload, "$.data.amountPaise")).isEqualTo(49_900);
        assertThat((String) JsonPath.read(payload, "$.data.merchantId")).isEqualTo(merchant);
        assertThat(payload).startsWith("{\"id\":\"").contains("\"type\":\"payment.succeeded\"");
    }

    @Test
    void thePayloadExposesNothingInternal() {
        endpoint("hook");

        String payload = (String) deliveriesFor(pay().id()).get(0).get("payload");

        assertThat(payload).doesNotContain("provider").doesNotContain(psp.name()).doesNotContain("attempt").doesNotContain("charge-ref");
    }

    @Test
    void aFailedPaymentIsAnnouncedWithItsReason() {
        endpoint("hook");
        directory.use(ScriptedProvider.returning("psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Declined("NO_FUNDS")));

        Payment payment = pay();

        Map<String, Object> delivery = deliveriesFor(payment.id()).get(0);
        assertThat(delivery).containsEntry("type", "payment.failed");
        assertThat((String) JsonPath.read((String) delivery.get("payload"), "$.data.failureReason")).contains("NO_FUNDS");
    }

    @Test
    void aMerchantWithoutEndpointsCostsNothing() {
        Payment payment = pay();

        assertThat(eventsFor(payment.id())).isZero();
        assertThat(deliveriesFor(payment.id())).isEmpty();
    }

    @Test
    void everySubscribedEndpointGetsItsOwnDeliveryOfTheSameEvent() {
        UUID first = endpoint("first");
        UUID second = endpoint("second");

        Payment payment = pay();

        List<Map<String, Object>> deliveries = deliveriesFor(payment.id());
        assertThat(deliveries).extracting(row -> row.get("endpoint_id")).containsExactlyInAnyOrder(first, second);
        assertThat(eventsFor(payment.id())).isEqualTo(1);
    }

    @Test
    void anEndpointReceivesOnlyTheEventTypesItSubscribedTo() {
        endpoint("refunds-only", "refund.succeeded");

        Payment payment = pay();
        assertThat(deliveriesFor(payment.id())).isEmpty();

        refunds.create(new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), merchant, Money.ofPaise(10_000)));

        assertThat(deliveriesFor(payment.id())).singleElement().satisfies(row -> assertThat(row).containsEntry("type", "refund.succeeded"));
    }

    @Test
    void aDisabledEndpointReceivesNothingNew() {
        UUID id = endpoint("hook");
        endpoints.setEnabled(id, merchant, false);

        assertThat(deliveriesFor(pay().id())).isEmpty();
    }

    @Test
    void aSucceededRefundIsAnnouncedWithoutInternalFields() {
        endpoint("hook");
        Payment payment = pay();

        var refund = refunds.create(new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), merchant, Money.ofPaise(10_000))).refund();

        Map<String, Object> delivery = deliveriesFor(payment.id()).get(1);
        String payload = (String) delivery.get("payload");
        assertThat(delivery).containsEntry("type", "refund.succeeded");
        assertThat((String) JsonPath.read(payload, "$.data.id")).isEqualTo(refund.id().toString());
        assertThat((String) JsonPath.read(payload, "$.data.paymentId")).isEqualTo(payment.id().toString());
        assertThat((Integer) JsonPath.read(payload, "$.data.amountPaise")).isEqualTo(10_000);
        assertThat(payload).doesNotContain("feeRefund").doesNotContain("refund-ref").doesNotContain(psp.name());
    }

    @Test
    void aFailedRefundIsAnnounced() {
        endpoint("hook");
        Payment payment = pay();
        psp.refundingWith(new RefundOutcome.Rejected("EXCEEDS_CHARGE"));

        refunds.create(new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), merchant, Money.ofPaise(10_000)));

        Map<String, Object> delivery = deliveriesFor(payment.id()).get(1);
        assertThat(delivery).containsEntry("type", "refund.failed");
        assertThat((String) JsonPath.read((String) delivery.get("payload"), "$.data.failureReason")).contains("EXCEEDS_CHARGE");
    }

    @Test
    void aPaymentsDeliveriesToOneEndpointAreNumberedInTheOrderTheyHappened() {
        endpoint("hook");
        Payment payment = pay();
        refunds.create(new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), merchant, Money.ofPaise(1_000)));
        refunds.create(new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), merchant, Money.ofPaise(2_000)));

        List<Map<String, Object>> deliveries = deliveriesFor(payment.id());

        assertThat(deliveries).extracting(row -> row.get("type"))
                .containsExactly("payment.succeeded", "refund.succeeded", "refund.succeeded");
        assertThat(deliveries).extracting(row -> (Long) row.get("id")).isSorted();
    }

    @Test
    void announcingTheSameOutcomeTwiceCreatesNoSecondEvent() {
        endpoint("hook");
        Payment payment = pay();

        tx.executeWithoutResult(status -> notifier.paymentCompleted(payment));

        assertThat(eventsFor(payment.id())).isEqualTo(1);
        assertThat(deliveriesFor(payment.id())).hasSize(1);
    }

    @Test
    void aRolledBackOutcomeLeavesNoNotificationBehind() {
        Payment payment = pay(); // no endpoint yet, so nothing was recorded
        endpoint("hook");

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    notifier.paymentCompleted(payment);
                    throw new IllegalStateException("the outcome could not be saved after all");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(eventsFor(payment.id())).isZero();
        assertThat(deliveriesFor(payment.id())).isEmpty();

        tx.executeWithoutResult(status -> notifier.paymentCompleted(payment));
        assertThat(deliveriesFor(payment.id())).hasSize(1);
    }

    @Test
    void aPaymentThatIsStillProcessingIsNotAnnounced() {
        endpoint("hook");
        Payment processing = Payment.create(merchant, Money.ofPaise(100), PaymentMethod.UPI, clock).startProcessing(clock);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> notifier.paymentCompleted(processing)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}