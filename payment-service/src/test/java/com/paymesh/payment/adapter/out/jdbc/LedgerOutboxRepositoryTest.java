package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.Concurrently;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.ledger.OutboxItem;
import com.paymesh.payment.domain.ledger.OutboxItem;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LedgerOutboxRepositoryTest extends PostgresTestSupport {

    private static final int ITEMS = 30;
    private static final int CLAIMERS = 8;

    @Autowired
    private LedgerOutboxRepository outbox;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private Clock clock;

    @Autowired 
    private JdbcClient jdbc;

    @Test
    void concurrentClaimersNeverReceiveTheSameItem() throws Exception {
        List<UUID> queued = new ArrayList<>();
        for (int i = 0; i < ITEMS; i++) {
            Payment payment = Payment.create("m-" + UUID.randomUUID(), Money.ofRupees(10), PaymentMethod.UPI, clock)
                    .startProcessing(clock)
                    .succeed("alpha", clock);
            payments.insert(payment);
            outbox.enqueue(payment.id(), Money.ofPaise(20), clock.instant());
            queued.add(payment.id());
        }

        List<List<OutboxItem>> claimed = Concurrently.run(CLAIMERS, () -> {
            List<OutboxItem> mine = new ArrayList<>();
            List<OutboxItem> batch;
            while (!(batch = outbox.claimDue(clock.instant(), Duration.ofMinutes(5), 4)).isEmpty()) {
                mine.addAll(batch);
            }
            return mine;
        });

        List<OutboxItem> all = claimed.stream().flatMap(List::stream).toList();
        assertThat(all).extracting(OutboxItem::id).doesNotHaveDuplicates();
        assertThat(all).extracting(OutboxItem::paymentId).containsAll(queued);
    }

    @Test
    void aClaimedItemIsNotDueAgainUntilItsLeaseExpires() {
        Payment payment = Payment.create("m-" + UUID.randomUUID(), Money.ofRupees(10), PaymentMethod.UPI, clock)
                .startProcessing(clock)
                .succeed("alpha", clock);
        payments.insert(payment);
        outbox.enqueue(payment.id(), Money.ofPaise(20), clock.instant());
        var now = clock.instant();

        List<OutboxItem> first = outbox.claimDue(now, Duration.ofMinutes(1), 1000);
        List<OutboxItem> second = outbox.claimDue(now, Duration.ofMinutes(1), 1000);
        List<OutboxItem> afterLease = outbox.claimDue(now.plus(Duration.ofMinutes(2)), Duration.ofMinutes(1), 1000);

        assertThat(first).extracting(OutboxItem::paymentId).contains(payment.id());
        assertThat(second).extracting(OutboxItem::paymentId).doesNotContain(payment.id());
        assertThat(afterLease).extracting(OutboxItem::paymentId).contains(payment.id());
    }

    @Test
    void statsCountPendingAndDeadRowsAndFindTheOldestPending() {
        var before = outbox.stats();
        Payment payment = Payment.create("m-" + UUID.randomUUID(), Money.ofRupees(10), PaymentMethod.UPI, clock)
                .startProcessing(clock)
                .succeed("alpha", clock);
        payments.insert(payment);
        outbox.enqueue(payment.id(), Money.ofPaise(20), clock.instant());

        var queued = outbox.stats();

        assertThat(queued.pending()).isEqualTo(before.pending() + 1);
        assertThat(queued.oldestPending()).isNotNull();

        long id = outbox.claimDue(clock.instant().plus(Duration.ofSeconds(1)), Duration.ofMinutes(5), 1000).stream()
                .filter(item -> item.paymentId().equals(payment.id()))
                .findFirst().orElseThrow().id();
        outbox.markDead(id, "test");

        var afterDeath = outbox.stats();
        assertThat(afterDeath.pending()).isEqualTo(before.pending());
        assertThat(afterDeath.dead()).isEqualTo(before.dead() + 1);
    }

    @Autowired
    private RefundRepository refundRepository;

    private Payment succeededPayment() {
        Payment payment = Payment.create("m-" + UUID.randomUUID(), Money.ofRupees(10), PaymentMethod.UPI, clock)
                .startProcessing(clock)
                .succeed("alpha", clock);
        payments.insert(payment);
        return payment;
    }

    private Refund succeededRefund(Payment payment) {
        Refund refund = Refund.create(UUID.randomUUID(), payment, "charge-ref", Money.ofPaise(500), clock);
        refundRepository.insertPending(refund, clock.instant().plusSeconds(30));
        refundRepository.settle(refund, refund.succeed("refund-ref", Money.ofPaise(10), clock));
        return refund;
    }

    @Test
    void aRefundRowIsClaimedAsARefundDeliveryAndACaptureRowAsACaptureDelivery() {
        Payment payment = succeededPayment();
        Refund refund = succeededRefund(payment);
        outbox.enqueue(payment.id(), Money.ofPaise(20), clock.instant());
        outbox.enqueueRefund(refund.id(), payment.id(), clock.instant());

        List<OutboxItem> claimed = outbox.claimDue(clock.instant().plusSeconds(1), Duration.ofMinutes(5), 10_000);

        assertThat(claimed).filteredOn(item -> item.paymentId().equals(payment.id())).hasSize(2);
        assertThat(claimed).anySatisfy(item -> assertThat(item).isInstanceOfSatisfying(OutboxItem.RefundDelivery.class,
                delivery -> assertThat(delivery.refundId()).isEqualTo(refund.id())));
        assertThat(claimed).anySatisfy(item -> assertThat(item).isInstanceOfSatisfying(OutboxItem.CaptureDelivery.class,
                delivery -> {
                    if (delivery.paymentId().equals(payment.id())) {
                        assertThat(delivery.fee()).isEqualTo(Money.ofPaise(20));
                    }
                }));
    }

    @Test
    void theCaptureFeeIsReadFromTheCaptureRow() {
        Payment payment = succeededPayment();
        outbox.enqueue(payment.id(), Money.ofPaise(998), clock.instant());

        assertThat(outbox.captureFee(payment.id())).contains(Money.ofPaise(998));
        assertThat(outbox.captureFee(UUID.randomUUID())).isEmpty();
    }

    @Test
    void aRefundCannotBeQueuedTwice() {
        Payment payment = succeededPayment();
        Refund refund = succeededRefund(payment);
        outbox.enqueueRefund(refund.id(), payment.id(), clock.instant());

        assertThatThrownBy(() -> outbox.enqueueRefund(refund.id(), payment.id(), clock.instant()))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aDeliveredCaptureOrRefundCanBeQueuedAgainButOneStillWaitingCannot() {
        Payment payment = succeededPayment();
        outbox.enqueue(payment.id(), Money.ofPaise(20), clock.instant());

        assertThat(outbox.requeueCapture(payment.id(), clock.instant())).isFalse(); // still PENDING

        jdbc.sql("UPDATE ledger_outbox SET status = 'DONE', completed_at = now() WHERE kind = 'CAPTURE' AND payment_id = :id")
                .param("id", payment.id()).update();
        assertThat(outbox.requeueCapture(payment.id(), clock.instant())).isTrue();
        assertThat(jdbc.sql("SELECT status FROM ledger_outbox WHERE kind = 'CAPTURE' AND payment_id = :id").param("id", payment.id())
                .query(String.class).single()).isEqualTo("PENDING");
        assertThat(outbox.requeueCapture(payment.id(), clock.instant())).isFalse();
        assertThat(outbox.requeueCapture(UUID.randomUUID(), clock.instant())).isFalse();
    }

    @Test
    void aRefundsEventCanBeQueuedAgainToo() {
        Payment payment = succeededPayment();
        Refund refund = succeededRefund(payment);
        outbox.enqueueRefund(refund.id(), payment.id(), clock.instant());
        jdbc.sql("UPDATE ledger_outbox SET status = 'DEAD' WHERE refund_id = :id").param("id", refund.id()).update();

        assertThat(outbox.requeueRefund(refund.id(), clock.instant())).isTrue();
        assertThat(outbox.requeueRefund(refund.id(), clock.instant())).isFalse();
    }
}