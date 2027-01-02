package com.paymesh.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.domain.IdempotencyRecord;
import com.paymesh.payment.domain.IdempotencyRepository;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentAttempt;
import com.paymesh.payment.domain.PaymentAttemptRepository;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.PaymentStatus;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.context.transaction.BeforeTransaction;

/** A crash is simulated by writing a PROCESSING payment directly, the state the normal path would never leave behind. */
@Transactional
@Import(StubProviders.class)
class StuckPaymentRecoveryTest extends PostgresTestSupport {

    @Autowired
    private StuckPaymentRecovery recovery;

    @Autowired
    private PaymentService payments;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private PaymentAttemptRepository attempts;

    @Autowired
    private IdempotencyRepository keys;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MeterRegistry meters;

    private final String merchant = "m-" + UUID.randomUUID();

    private static Instant later() {
        return Instant.now().plus(Duration.ofHours(1));
    }

    private Payment stuck(long paise) {
        Payment payment = Payment.create(merchant, Money.ofPaise(paise), PaymentMethod.UPI, clock).startProcessing(clock);
        paymentRepository.insert(payment);
        return payment;
    }

    private void attempt(Payment payment, int number, ChargeOutcome outcome) {
        attempts.insert(PaymentAttempt.of(payment.id(), number, "alpha", outcome, 5, clock.instant()));
    }

    private Payment stored(Payment payment) {
        return paymentRepository.findById(payment.id()).orElseThrow();
    }

    private long outboxRows(Payment payment) {
        return jdbc.sql("SELECT count(*) FROM ledger_outbox WHERE payment_id = :id").param("id", payment.id()).query(Long.class).single();
    }

    private double recovered(String status) {
        return meters.counter("paymesh.payments.recovered", "status", status).count();
    }

    @BeforeTransaction
    void clearProcessingPaymentsFromOtherTests() {
        jdbc.sql("""
                UPDATE payments
                SET status = 'FAILED',
                    failure_reason = 'test isolation cleanup',
                    updated_at = CURRENT_TIMESTAMP
                WHERE status = 'PROCESSING'
                """).update();
    }

    @Test
    void aPaymentTheProviderApprovedButWeNeverSettledSucceedsAndItsLedgerEntryIsQueued() {
        Payment payment = stuck(49_900);
        attempt(payment, 1, new ChargeOutcome.Approved("ref"));
        double before = recovered("succeeded");

        recovery.runOnce(later());

        assertThat(stored(payment).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(stored(payment).provider()).isEqualTo("alpha");
        assertThat(outboxRows(payment)).isEqualTo(1);
        assertThat(recovered("succeeded") - before).isEqualTo(1);
    }

    @Test
    void aPaymentThatNeverRecordedAnOutcomeIsFailedAndNeverQueuedForTheLedger() {
        Payment payment = stuck(10_000);
        double before = recovered("failed");

        recovery.runOnce(later());

        assertThat(stored(payment).status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(stored(payment).failureReason()).contains("interrupted");
        assertThat(outboxRows(payment)).isZero();
        assertThat(recovered("failed") - before).isEqualTo(1);
    }

    @Test
    void aPaymentWhoseOnlyAttemptsFailedToAnswerIsFailedToo() {
        Payment payment = stuck(10_000);
        attempt(payment, 1, new ChargeOutcome.Unavailable("HTTP 503"));
        attempt(payment, 2, new ChargeOutcome.Declined("NO_FUNDS"));

        recovery.runOnce(later());

        assertThat(stored(payment).status()).isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    void aRecentPaymentIsLeftAloneBecauseItMayStillBeRunning() {
        Payment payment = stuck(10_000);

        recovery.runOnce(); // right now: it is seconds old, well inside the threshold

        assertThat(stored(payment).status()).isEqualTo(PaymentStatus.PROCESSING);
    }

    @Test
    void aPaymentThatAlreadyFinishedIsLeftAlone() {
        Payment payment = stuck(10_000);
        Payment done = payment.succeed("alpha", clock);
        paymentRepository.update(payment, done);

        recovery.runOnce(later());

        assertThat(stored(payment)).isEqualTo(done);
        assertThat(outboxRows(payment)).isZero(); // it was settled by hand, so nothing was queued, and recovery queued nothing more
    }

    @Test
    void recoveringTwiceChangesNothingTheSecondTime() {
        Payment payment = stuck(49_900);
        attempt(payment, 1, new ChargeOutcome.Approved("ref"));

        recovery.runOnce(later());
        recovery.runOnce(later());

        assertThat(stored(payment).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(outboxRows(payment)).isEqualTo(1);
    }

    @Test
    void aPaymentThatFinishedMeanwhileCannotBeSettledTwice() {
        Payment payment = stuck(49_900);
        attempt(payment, 1, new ChargeOutcome.Approved("ref"));
        payments.recoverStuck(payment); // the first settle wins

        assertThatThrownBy(() -> payments.recoverStuck(payment)) // a slower sweeper still holds the old PROCESSING copy
                .isInstanceOf(IllegalStateException.class);

        assertThat(outboxRows(payment)).isEqualTo(1);
    }

    @Test
    void aMerchantsRetryIsNoLongerToldTheRequestIsInProgressOnceRecoveryHasRun() {
        CreatePaymentCommand command =
                new CreatePaymentCommand("key-" + UUID.randomUUID(), merchant, Money.ofPaise(49_900), PaymentMethod.UPI);
        Payment payment = Payment.create(merchant, command.amount(), command.method(), clock).startProcessing(clock);
        tx.executeWithoutResult(status -> {
            keys.claim(new IdempotencyRecord(merchant, command.idempotencyKey(), command.fingerprint(), payment.id(), payment.createdAt()));
            paymentRepository.insert(payment);
        });
        attempt(payment, 1, new ChargeOutcome.Approved("ref"));
        assertThatThrownBy(() -> payments.create(command)).isInstanceOf(RequestInProgressException.class);

        recovery.runOnce(later());

        PaymentResult replay = payments.create(command);
        assertThat(replay.created()).isFalse();
        assertThat(replay.view().payment().id()).isEqualTo(payment.id());
        assertThat(replay.view().payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
    }
}