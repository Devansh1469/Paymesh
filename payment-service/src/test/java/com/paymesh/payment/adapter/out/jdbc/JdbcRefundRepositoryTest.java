package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.Concurrently;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.refund.ClaimedRefund;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStats;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcRefundRepositoryTest extends PostgresTestSupport {

    @Autowired
    private RefundRepository repository;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcClient jdbc;

    private Payment payment(long paise) {
        Payment payment = Payment.create("m-" + UUID.randomUUID(), Money.ofPaise(paise), PaymentMethod.UPI, clock)
                .startProcessing(clock)
                .succeed("alpha", clock);
        payments.insert(payment);
        return payment;
    }

    private Refund pending(Payment payment, long paise) {
        return Refund.create(UUID.randomUUID(), payment, "charge-ref", Money.ofPaise(paise), clock);
    }

    /** Already due, so a claim finds it straight away. */
    private Refund dueRefund(Payment payment, long paise) {
        Refund refund = pending(payment, paise);
        repository.insertPending(refund, clock.instant().minusSeconds(1));
        return refund;
    }

    @Test
    void roundTripsAPendingRefund() {
        Payment payment = payment(10_000);
        Refund refund = pending(payment, 4_000);

        repository.insertPending(refund, clock.instant().plusSeconds(30));

        assertThat(repository.findById(refund.id())).contains(refund);
    }

    @Test
    void roundTripsASettledRefund() {
        Payment payment = payment(10_000);
        Refund refund = pending(payment, 4_000);
        repository.insertPending(refund, clock.instant().plusSeconds(30));
        Refund done = refund.succeed("refund-ref", Money.ofPaise(80), clock);

        assertThat(repository.settle(refund, done)).isTrue();

        assertThat(repository.findById(refund.id())).contains(done);
    }

    @Test
    void reservedCountsPendingAndSucceededButNotFailedAndRefundedCountsOnlySucceeded() {
        Payment payment = payment(10_000);
        Refund succeeded = pending(payment, 1_000);
        Refund failed = pending(payment, 2_000);
        Refund waiting = pending(payment, 4_000);
        for (Refund refund : List.of(succeeded, failed, waiting)) {
            repository.insertPending(refund, clock.instant().plusSeconds(30));
        }
        repository.settle(succeeded, succeeded.succeed("r", Money.ofPaise(0), clock));
        repository.settle(failed, failed.fail("refused", clock));

        assertThat(repository.reservedFor(payment.id())).isEqualTo(1_000 + 4_000);
        assertThat(repository.refundedFor(payment.id())).isEqualTo(1_000);
    }

    @Test
    void aRefundCanOnlyBeSettledOnce() {
        Payment payment = payment(10_000);
        Refund refund = pending(payment, 4_000);
        repository.insertPending(refund, clock.instant().plusSeconds(30));

        assertThat(repository.settle(refund, refund.succeed("first", Money.ofPaise(0), clock))).isTrue();
        assertThat(repository.settle(refund, refund.fail("second", clock))).isFalse();

        assertThat(repository.findById(refund.id())).get().extracting(Refund::status).isEqualTo(RefundStatus.SUCCEEDED);
    }

    @Test
    void listsAPaymentsRefundsOldestFirst() {
        Payment payment = payment(10_000);
        Refund first = pending(payment, 1_000);
        repository.insertPending(first, clock.instant().plusSeconds(30));
        Refund second = pending(payment, 2_000);
        repository.insertPending(second, clock.instant().plusSeconds(30));

        assertThat(repository.findByPaymentId(payment.id())).extracting(Refund::id).containsExactly(first.id(), second.id());
    }

    @Test
    void aFreshRefundIsLeasedToItsRequestAndNotDueForTheWorker() {
        Payment payment = payment(10_000);
        Refund refund = pending(payment, 4_000);
        repository.insertPending(refund, clock.instant().plusSeconds(30));

        List<ClaimedRefund> claimed = repository.claimDue(clock.instant(), Duration.ofMinutes(1), 1_000);

        assertThat(claimed).extracting(c -> c.refund().id()).doesNotContain(refund.id());
    }

    @Test
    void aClaimedRefundIsNotDueAgainUntilItsLeaseExpires() {
        Payment payment = payment(10_000);
        Refund refund = dueRefund(payment, 4_000);
        Instant now = clock.instant();

        List<ClaimedRefund> first = repository.claimDue(now, Duration.ofMinutes(1), 1_000);
        List<ClaimedRefund> second = repository.claimDue(now, Duration.ofMinutes(1), 1_000);
        List<ClaimedRefund> afterLease = repository.claimDue(now.plus(Duration.ofMinutes(2)), Duration.ofMinutes(1), 1_000);

        assertThat(first).extracting(c -> c.refund().id()).contains(refund.id());
        assertThat(first.stream().filter(c -> c.refund().id().equals(refund.id())).findFirst().orElseThrow().attempts())
                .isEqualTo(2); // the inline attempt was the first
        assertThat(second).extracting(c -> c.refund().id()).doesNotContain(refund.id());
        assertThat(afterLease).extracting(c -> c.refund().id()).contains(refund.id());
    }

    @Test
    void concurrentClaimersNeverReceiveTheSameRefund() throws Exception {
        List<UUID> queued = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            queued.add(dueRefund(payment(1_000), 100).id());
        }

        List<List<ClaimedRefund>> claimed = Concurrently.run(8, () -> {
            List<ClaimedRefund> mine = new ArrayList<>();
            List<ClaimedRefund> batch;
            while (!(batch = repository.claimDue(clock.instant(), Duration.ofMinutes(5), 4)).isEmpty()) {
                mine.addAll(batch);
            }
            return mine;
        });

        List<UUID> all = claimed.stream().flatMap(List::stream).map(c -> c.refund().id()).toList();
        assertThat(all).doesNotHaveDuplicates();
        assertThat(all).containsAll(queued);
    }

    @Test
    void reschedulingPushesTheRefundBackAndRecordsWhy() {
        Payment payment = payment(10_000);
        Refund refund = dueRefund(payment, 4_000);
        Instant next = clock.instant().plus(Duration.ofHours(1));

        repository.reschedule(refund.id(), next, "HTTP 503");

        assertThat(repository.claimDue(clock.instant(), Duration.ofMinutes(1), 1_000))
                .extracting(c -> c.refund().id()).doesNotContain(refund.id());
        assertThat(jdbc.sql("SELECT last_error FROM refunds WHERE id = :id").param("id", refund.id()).query(String.class).single())
                .isEqualTo("HTTP 503");
    }

    @Test
    void statsCountPendingRefundsAndFindTheOldest() {
        RefundStats before = repository.stats();
        Payment payment = payment(10_000);
        repository.insertPending(pending(payment, 1_000), clock.instant().plusSeconds(30));

        RefundStats after = repository.stats();

        assertThat(after.pending()).isEqualTo(before.pending() + 1);
        assertThat(after.oldestPending()).isNotNull();
    }
}