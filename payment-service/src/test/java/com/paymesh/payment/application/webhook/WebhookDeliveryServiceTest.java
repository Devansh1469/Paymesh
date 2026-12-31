package com.paymesh.payment.application.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.ScriptedWebhookSender;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.StubWebhooks;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.PaymentService;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import com.paymesh.payment.domain.webhook.SendOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@Import({StubProviders.class, StubWebhooks.class})
class WebhookDeliveryServiceTest extends PostgresTestSupport {

    @Autowired
    private PaymentService payments;

    @Autowired
    private WebhookEndpointService endpointService;

    @Autowired
    private WebhookDeliveryService deliveryService;

    @Autowired
    private WebhookDispatcher dispatcher;

    @Autowired
    private ScriptedWebhookSender sender;

    @Autowired
    private SwitchableProviderSelector directory;

    private final String merchant = "m-" + UUID.randomUUID();
    private String url;

    @BeforeEach
    void setUp() {
        directory.use(ScriptedProvider.returning("psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Approved("ref")));
        sender.reset();
        Instant farAhead = Instant.now().plus(Duration.ofDays(3));
        for (int guard = 0; guard < 500 && dispatcher.runOnce(farAhead) > 0; guard++) {
            // empty the queue other tests left behind
        }
        sender.reset();
        url = "http://127.0.0.1:9/" + UUID.randomUUID();
        endpointService.create(new CreateEndpointCommand(merchant, url, Set.of()));
        payments.create(new CreatePaymentCommand("key-" + UUID.randomUUID(), merchant, Money.ofPaise(1_000), PaymentMethod.UPI));
    }

    private DeliverySummary only() {
        List<DeliverySummary> all = deliveryService.list(merchant, null, 50);
        return all.get(all.size() - 1); // the oldest
    }

    @Test
    void aDeliveredEventCanBeSentAgainAndTheMerchantReceivesTheSameEventId() {
        dispatcher.runOnce();
        DeliverySummary original = only();
        assertThat(original.status()).isEqualTo(DeliveryStatus.DELIVERED);

        DeliverySummary replay = deliveryService.replay(original.id(), merchant);

        assertThat(replay.id()).isGreaterThan(original.id());
        assertThat(replay.eventId()).isEqualTo(original.eventId());
        assertThat(replay.status()).isEqualTo(DeliveryStatus.PENDING);
        dispatcher.runOnce();
        assertThat(sender.requestsTo(url)).hasSize(2);
        assertThat(sender.requestsTo(url).get(1).eventId()).isEqualTo(original.eventId());
    }

    @Test
    void aDeliveryThatGaveUpCanBeReplayed() {
        sender.behave(request -> new SendOutcome.Failed(500, "HTTP 500"));
        dispatcher.runOnce();
        dispatcher.runOnce(Instant.now().plus(Duration.ofHours(25)));
        DeliverySummary dead = only();
        assertThat(dead.status()).isEqualTo(DeliveryStatus.DEAD);

        sender.behave(request -> new SendOutcome.Delivered(200));
        DeliverySummary replay = deliveryService.replay(dead.id(), merchant);
        dispatcher.runOnce();

        assertThat(deliveryService.list(merchant, DeliveryStatus.DELIVERED, 10)).extracting(DeliverySummary::id).contains(replay.id());
    }

    @Test
    void aDeliveryStillWaitingCannotBeReplayed() {
        DeliverySummary waiting = only();

        assertThatThrownBy(() -> deliveryService.replay(waiting.id(), merchant))
                .isInstanceOf(WebhookConflictException.class)
                .hasMessageContaining("nothing to replay");
    }

    @Test
    void aReplayCannotBeQueuedWhileAnEarlierReplayIsStillWaiting() {
        dispatcher.runOnce();
        DeliverySummary original = only();
        deliveryService.replay(original.id(), merchant);

        assertThatThrownBy(() -> deliveryService.replay(original.id(), merchant))
                .isInstanceOf(WebhookConflictException.class)
                .hasMessageContaining("already waiting");
    }

    @Test
    void anotherMerchantsDeliveryOrAnUnknownOneIsNotFound() {
        dispatcher.runOnce();
        DeliverySummary original = only();

        assertThatThrownBy(() -> deliveryService.replay(original.id(), "someone-else")).isInstanceOf(DeliveryNotFoundException.class);
        assertThatThrownBy(() -> deliveryService.replay(Long.MAX_VALUE, merchant)).isInstanceOf(DeliveryNotFoundException.class);
    }
}