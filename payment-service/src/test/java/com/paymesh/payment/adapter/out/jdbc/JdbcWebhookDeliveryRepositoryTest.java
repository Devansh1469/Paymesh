package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.payment.Concurrently;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.webhook.ClaimedDelivery;
import com.paymesh.payment.domain.webhook.DeliveryStats;
import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Rows are written with raw SQL, so every case controls exactly what is in the table. */
class JdbcWebhookDeliveryRepositoryTest extends PostgresTestSupport {

    @Autowired
    private WebhookDeliveryRepository repository;

    @Autowired
    private JdbcClient jdbc;

    private final String merchant = "m-" + UUID.randomUUID();

    private UUID payment() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO payments (id, merchant_id, amount_paise, method, status, provider, created_at, updated_at)
                        VALUES (:id, :merchant, 100, 'UPI', 'SUCCEEDED', 'alpha', :at, :at)
                        """)
                .param("id", id).param("merchant", merchant).param("at", OffsetDateTime.now()).update();
        return id;
    }

    private UUID endpoint(boolean enabled) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO webhook_endpoints (id, merchant_id, url, enabled, secret_ciphertext, created_at, updated_at)
                        VALUES (:id, :merchant, :url, :enabled, 'cipher', :at, :at)
                        """)
                .param("id", id).param("merchant", merchant).param("url", "https://example.com/" + id)
                .param("enabled", enabled).param("at", OffsetDateTime.now()).update();
        return id;
    }

    private UUID event(UUID paymentId, String type) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO webhook_events (id, merchant_id, payment_id, type, payload, created_at)
                        VALUES (:id, :merchant, :paymentId, :type, '{"id":"x"}', :at)
                        """)
                .param("id", id).param("merchant", merchant).param("paymentId", paymentId).param("type", type)
                .param("at", OffsetDateTime.now()).update();
        return id;
    }

    private long delivery(UUID eventId, UUID endpointId, UUID paymentId, Instant nextAttempt) {
        return jdbc.sql("""
                        INSERT INTO webhook_deliveries (event_id, endpoint_id, payment_id, next_attempt_at, created_at)
                        VALUES (:eventId, :endpointId, :paymentId, :next, :next)
                        RETURNING id
                        """)
                .param("eventId", eventId).param("endpointId", endpointId).param("paymentId", paymentId)
                .param("next", Timestamps.toDb(nextAttempt))
                .query(Long.class).single();
    }

    private static Instant past() {
        return Instant.now().minusSeconds(60);
    }

    private List<Long> claimedIds(Instant now) {
        return repository.claimDue(now, Duration.ofMinutes(5), 100_000).stream().map(ClaimedDelivery::id).toList();
    }

    @Test
    void claimsADueDeliveryCountsTheAttemptAndLeasesIt() {
        UUID payment = payment();
        long id = delivery(event(payment, "payment.succeeded"), endpoint(true), payment, past());

        List<ClaimedDelivery> first = repository.claimDue(Instant.now(), Duration.ofMinutes(5), 100_000);

        assertThat(first).filteredOn(d -> d.id() == id).singleElement().satisfies(d -> {
            assertThat(d.attempts()).isEqualTo(1);
            assertThat(d.payload()).isEqualTo("{\"id\":\"x\"}");
            assertThat(d.paymentId()).isEqualTo(payment);
        });
        assertThat(claimedIds(Instant.now())).doesNotContain(id); // leased
        assertThat(claimedIds(Instant.now().plus(Duration.ofMinutes(6)))).contains(id); // lease expired
    }

    @Test
    void aDeliveryThatIsNotDueYetIsLeftAlone() {
        UUID payment = payment();
        long id = delivery(event(payment, "payment.succeeded"), endpoint(true), payment, Instant.now().plusSeconds(3_600));

        assertThat(claimedIds(Instant.now())).doesNotContain(id);
    }

    @Test
    void aPaymentsEventsOnOneEndpointAreClaimedOneAtATimeInOrder() {
        UUID payment = payment();
        UUID endpoint = endpoint(true);
        long first = delivery(event(payment, "payment.succeeded"), endpoint, payment, past());
        long second = delivery(event(payment, "refund.succeeded"), endpoint, payment, past());
        long third = delivery(event(payment, "refund.succeeded"), endpoint, payment, past());

        assertThat(claimedIds(Instant.now())).contains(first).doesNotContain(second, third);

        repository.markDelivered(first, Instant.now(), 200);
        assertThat(claimedIds(Instant.now())).contains(second).doesNotContain(third);

        repository.markDelivered(second, Instant.now(), 200);
        assertThat(claimedIds(Instant.now())).contains(third);
    }

    @Test
    void anEarlierDeliveryThatIsWaitingOutABackoffStillHoldsBackTheNextOne() {
        UUID payment = payment();
        UUID endpoint = endpoint(true);
        long first = delivery(event(payment, "payment.succeeded"), endpoint, payment, past());
        long second = delivery(event(payment, "refund.succeeded"), endpoint, payment, past());
        repository.reschedule(first, Instant.now().plusSeconds(3_600), 503, "HTTP 503");

        assertThat(claimedIds(Instant.now())).doesNotContain(first, second);
    }

    @Test
    void aDeadDeliveryReleasesTheNextEvent() {
        UUID payment = payment();
        UUID endpoint = endpoint(true);
        long first = delivery(event(payment, "payment.succeeded"), endpoint, payment, past());
        long second = delivery(event(payment, "refund.succeeded"), endpoint, payment, past());

        repository.markDead(first, 500, "HTTP 500");

        assertThat(claimedIds(Instant.now())).contains(second);
    }

    @Test
    void differentPaymentsAndDifferentEndpointsDoNotHoldEachOtherBack() {
        UUID paymentA = payment();
        UUID paymentB = payment();
        UUID endpointOne = endpoint(true);
        UUID endpointTwo = endpoint(true);
        long a = delivery(event(paymentA, "payment.succeeded"), endpointOne, paymentA, past());
        long b = delivery(event(paymentB, "payment.succeeded"), endpointOne, paymentB, past());
        long c = delivery(event(paymentA, "payment.succeeded"), endpointTwo, paymentA, past());

        assertThat(claimedIds(Instant.now())).contains(a, b, c);
    }

    @Test
    void aDisabledEndpointIsNotClaimed() {
        UUID payment = payment();
        long id = delivery(event(payment, "payment.succeeded"), endpoint(false), payment, past());

        assertThat(claimedIds(Instant.now())).doesNotContain(id);
    }

    @Test
    void concurrentClaimersNeverReceiveTheSameDelivery() throws Exception {
        UUID endpoint = endpoint(true);
        List<Long> queued = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            UUID payment = payment();
            queued.add(delivery(event(payment, "payment.succeeded"), endpoint, payment, past()));
        }

        List<List<Long>> claimed = Concurrently.run(8, () -> {
            List<Long> mine = new ArrayList<>();
            List<ClaimedDelivery> batch;
            while (!(batch = repository.claimDue(Instant.now(), Duration.ofMinutes(5), 4)).isEmpty()) {
                batch.forEach(d -> mine.add(d.id()));
            }
            return mine;
        });

        List<Long> all = claimed.stream().flatMap(List::stream).toList();
        assertThat(all).doesNotHaveDuplicates();
        assertThat(all).containsAll(queued);
    }

    @Test
    void aSettledDeliveryCannotBeOverwrittenByALateWriter() {
        UUID payment = payment();
        long id = delivery(event(payment, "payment.succeeded"), endpoint(true), payment, past());

        repository.markDelivered(id, Instant.now(), 200);
        repository.markDead(id, 500, "late");
        repository.reschedule(id, Instant.now().plusSeconds(60), 500, "late");

        DeliverySummary stored = repository.find(id, merchant).orElseThrow();
        assertThat(stored.status()).isEqualTo(DeliveryStatus.DELIVERED);
        assertThat(stored.lastStatusCode()).isEqualTo(200);
        assertThat(stored.deliveredAt()).isNotNull();
    }

    @Test
    void reschedulingRecordsWhyAndPushesTheDeliveryBack() {
        UUID payment = payment();
        long id = delivery(event(payment, "payment.succeeded"), endpoint(true), payment, past());
        Instant next = Instant.now().plus(Duration.ofHours(1));

        repository.reschedule(id, next, 503, "HTTP 503");

        DeliverySummary stored = repository.find(id, merchant).orElseThrow();
        assertThat(stored.status()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(stored.lastStatusCode()).isEqualTo(503);
        assertThat(stored.lastError()).isEqualTo("HTTP 503");
        assertThat(stored.nextAttemptAt()).isCloseTo(next, org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.MILLIS));
    }

    @Test
    void aLongErrorIsCappedToWhatStorageAllows() {
        UUID payment = payment();
        long id = delivery(event(payment, "payment.succeeded"), endpoint(true), payment, past());

        repository.reschedule(id, Instant.now().plusSeconds(60), null, "x".repeat(1_000));

        assertThat(repository.find(id, merchant).orElseThrow().lastError()).hasSize(255);
    }

    @Test
    void aReplayQueuesTheEventAgainButOnlyOnceWhileItIsWaiting() {
        UUID payment = payment();
        UUID endpoint = endpoint(true);
        UUID event = event(payment, "payment.succeeded");
        long first = delivery(event, endpoint, payment, past());
        repository.markDelivered(first, Instant.now(), 200);

        OptionalLong replay = repository.insertReplay(event, endpoint, payment, Instant.now());
        OptionalLong again = repository.insertReplay(event, endpoint, payment, Instant.now());

        assertThat(replay).isPresent();
        assertThat(replay.getAsLong()).isGreaterThan(first);
        assertThat(again).isEmpty();
    }

    @Test
    void aMerchantOnlySeesItsOwnDeliveries() {
        UUID payment = payment();
        long id = delivery(event(payment, "payment.succeeded"), endpoint(true), payment, past());

        assertThat(repository.find(id, merchant)).isPresent();
        assertThat(repository.find(id, "someone-else")).isEmpty();
        assertThat(repository.list("someone-else", null, 10)).isEmpty();
    }

    @Test
    void statsCountPendingAndDeadDeliveries() {
        DeliveryStats before = repository.stats();
        UUID payment = payment();
        UUID endpoint = endpoint(true);
        long pending = delivery(event(payment, "payment.succeeded"), endpoint, payment, past());
        long dead = delivery(event(payment, "refund.succeeded"), endpoint, payment, past());
        repository.markDead(dead, 500, "HTTP 500");

        DeliveryStats after = repository.stats();

        assertThat(after.pending()).isEqualTo(before.pending() + 1);
        assertThat(after.dead()).isEqualTo(before.dead() + 1);
        assertThat(after.earliestDue()).isNotNull();
        assertThat(pending).isNotEqualTo(dead);
    }
}