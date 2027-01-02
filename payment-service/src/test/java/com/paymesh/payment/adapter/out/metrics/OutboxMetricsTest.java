package com.paymesh.payment.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.MutableClock;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.ledger.OutboxItem;
import com.paymesh.payment.domain.ledger.OutboxStats;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OutboxMetricsTest {

    private static final class FakeOutbox implements LedgerOutboxRepository {
        OutboxStats stats = new OutboxStats(0, 0, null);
        boolean failing;
        int reads;

        @Override
        public OutboxStats stats() {
            reads++;
            if (failing) {
                throw new IllegalStateException("database down");
            }
            return stats;
        }

        @Override
        public void enqueue(UUID paymentId, Money fee, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<OutboxItem> claimDue(Instant now, Duration lease, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markDone(long id, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void reschedule(long id, Instant nextAttemptAt, String error) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markDead(long id, String error) {
            throw new UnsupportedOperationException();
        }

                @Override
        public void enqueueRefund(UUID refundId, UUID paymentId, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Money> captureFee(UUID paymentId) {
            throw new UnsupportedOperationException();
        }

                @Override
        public boolean requeueCapture(UUID paymentId, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean requeueRefund(UUID refundId, Instant now) {
            throw new UnsupportedOperationException();
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final FakeOutbox outbox = new FakeOutbox();
    private final MeterRegistry registry = new SimpleMeterRegistry();

    private void bind() {
        new OutboxMetrics(outbox, clock).bindTo(registry);
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }

    @Test
    void reportsPendingDeadAndTheAgeOfTheOldestPendingCapture() {
        outbox.stats = new OutboxStats(7, 2, clock.instant().minusSeconds(90));
        bind();

        assertThat(gauge("paymesh.outbox.pending")).isEqualTo(7);
        assertThat(gauge("paymesh.outbox.dead")).isEqualTo(2);
        assertThat(gauge("paymesh.outbox.oldest.pending.age")).isEqualTo(90);
    }

    @Test
    void anEmptyOutboxHasNoAge() {
        bind();

        assertThat(gauge("paymesh.outbox.oldest.pending.age")).isZero();
    }

    @Test
    void readsAreCachedForAFewSeconds() {
        outbox.stats = new OutboxStats(1, 0, null);
        bind();

        gauge("paymesh.outbox.pending");
        gauge("paymesh.outbox.dead");
        gauge("paymesh.outbox.oldest.pending.age");
        assertThat(outbox.reads).isEqualTo(1);

        clock.advance(Duration.ofSeconds(6));
        gauge("paymesh.outbox.pending");
        assertThat(outbox.reads).isEqualTo(2);
    }

    @Test
    void aDatabaseFailureShowsAsNaNAndNeverAsZero() {
        outbox.failing = true;
        bind();

        assertThat(gauge("paymesh.outbox.pending")).isNaN();
        assertThat(gauge("paymesh.outbox.oldest.pending.age")).isNaN();
    }
}