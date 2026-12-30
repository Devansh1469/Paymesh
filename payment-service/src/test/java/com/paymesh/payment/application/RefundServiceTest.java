package com.paymesh.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.Concurrently;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentStatus;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundNotAllowedException;
import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Every test gets its own merchant and its own provider name. The database is shared, so a refund left
 * pending by another test must find no provider by that name here, and cannot be processed by this
 * test's scripted provider.
 */
@Import(StubProviders.class)
class RefundServiceTest extends PostgresTestSupport {

    @Autowired
    private PaymentService payments;

    @Autowired
    private RefundService refunds;

    @Autowired
    private RefundProcessor processor;

    @Autowired
    private RefundRepository refundRepository;

    @Autowired
    private SwitchableProviderSelector directory;

    @Autowired
    private JdbcClient jdbc;

    private final String merchant = "m-" + UUID.randomUUID();
    private final ScriptedProvider psp = newPsp();

    private static ScriptedProvider newPsp() {
        return ScriptedProvider.returning(
                        "psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Approved("charge-ref"))
                .refundingWith(new RefundOutcome.Refunded("refund-ref"));
    }

    @BeforeEach
    void usePsp() {
        directory.use(psp);
    }

    private Payment pay(ScriptedProvider through, long paise) {
        directory.use(through);
        return payments.create(new CreatePaymentCommand("key-" + UUID.randomUUID(), merchant, Money.ofPaise(paise), PaymentMethod.UPI))
                .view()
                .payment();
    }

    private Payment pay(long paise) {
        return pay(psp, paise);
    }

    private RefundCommand refundWithKey(String key, Payment payment, long paise) {
        return new RefundCommand(key, payment.id(), merchant, Money.ofPaise(paise));
    }

    private RefundCommand refund(Payment payment, long paise) {
        return refundWithKey("rk-" + UUID.randomUUID(), payment, paise);
    }

    private Map<String, Object> outboxRowFor(UUID refundId) {
        return jdbc.sql("SELECT kind, status FROM ledger_outbox WHERE refund_id = :id").param("id", refundId).query().singleRow();
    }

    private long outboxRowsFor(UUID refundId) {
        return jdbc.sql("SELECT count(*) FROM ledger_outbox WHERE refund_id = :id").param("id", refundId).query(Long.class).single();
    }

    private String lastError(UUID refundId) {
        return jdbc.sql("SELECT last_error FROM refunds WHERE id = :id").param("id", refundId).query(String.class).single();
    }

    private Refund stored(UUID refundId) {
        return refundRepository.findById(refundId).orElseThrow();
    }

    private static Instant later() {
        return Instant.now().plus(Duration.ofHours(1));
    }

    // ---- creating a refund --------------------------------------------------------------------

    @Test
    void aRefundSucceedsAtOnceAndQueuesItsEventWithItsFeeShare() {
        Payment payment = pay(49_900);

        RefundResult result = refunds.create(refund(payment, 10_000));

        assertThat(result.created()).isTrue();
        assertThat(result.refund().status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(result.refund().pspReference()).isEqualTo("refund-ref");
        assertThat(result.refund().feeRefund()).isEqualTo(Money.ofPaise(200)); // 2% of 10,000
        assertThat(psp.refundCalls()).isEqualTo(1);
        assertThat(outboxRowFor(result.refund().id())).containsEntry("kind", "REFUND").containsEntry("status", "PENDING");
    }

    @Test
    void theRefundGoesToTheProviderThatCapturedThePaymentWithItsChargeReference() {
        Payment payment = pay(49_900);

        Refund refund = refunds.create(refund(payment, 10_000)).refund();

        assertThat(refund.provider()).isEqualTo(psp.name());
        assertThat(refund.chargeReference()).isEqualTo("charge-ref");
    }

    @Test
    void refundsInPartsAddUpToThePaymentAndReturnExactlyTheCapturedFee() {
        Payment payment = pay(12_345); // a 2% fee of 246.9 rounds to 247

        refunds.create(refund(payment, 4_115));
        refunds.create(refund(payment, 4_115));
        refunds.create(refund(payment, 4_115));

        long feeReturned = jdbc.sql("SELECT SUM(fee_refund_paise) FROM refunds WHERE payment_id = :id")
                .param("id", payment.id()).query(Long.class).single();
        long capturedFee = jdbc.sql("SELECT fee_paise FROM ledger_outbox WHERE payment_id = :id AND kind = 'CAPTURE'")
                .param("id", payment.id()).query(Long.class).single();
        assertThat(capturedFee).isEqualTo(247);
        assertThat(feeReturned).isEqualTo(247);
        assertThatThrownBy(() -> refunds.create(refund(payment, 1))).isInstanceOf(RefundNotAllowedException.class);
    }

    @Test
    void aRefundCannotExceedWhatIsLeft() {
        Payment payment = pay(49_900);

        assertThatThrownBy(() -> refunds.create(refund(payment, 49_901))).isInstanceOf(RefundNotAllowedException.class);

        assertThat(refunds.create(refund(payment, 49_900)).refund().status()).isEqualTo(RefundStatus.SUCCEEDED);
    }

    @Test
    void aRefusedRefundLeavesNoTraceAndItsKeyCanBeUsedAgain() {
        Payment payment = pay(1_000);
        String key = "rk-" + UUID.randomUUID();
        assertThatThrownBy(() -> refunds.create(refundWithKey(key, payment, 2_000))).isInstanceOf(RefundNotAllowedException.class);

        RefundResult result = refunds.create(refundWithKey(key, payment, 1_000));

        assertThat(result.created()).isTrue();
        assertThat(result.refund().status()).isEqualTo(RefundStatus.SUCCEEDED);
    }

    @Test
    void onlyASucceededPaymentCanBeRefunded() {
        ScriptedProvider declining = ScriptedProvider.returning(
                "psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Declined("NO_FUNDS"));
        Payment declined = pay(declining, 1_000);
        assertThat(declined.status()).isEqualTo(PaymentStatus.FAILED);

        assertThatThrownBy(() -> refunds.create(refund(declined, 100)))
                .isInstanceOf(RefundNotAllowedException.class)
                .hasMessageContaining("FAILED");
    }

    @Test
    void anotherMerchantsPaymentLooksLikeOneThatDoesNotExist() {
        Payment payment = pay(1_000);
        RefundCommand stranger = new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), "someone-else", Money.ofPaise(100));

        assertThatThrownBy(() -> refunds.create(stranger)).isInstanceOf(PaymentNotFoundException.class);
    }

    @Test
    void anUnknownPaymentIsNotFound() {
        RefundCommand command = new RefundCommand("rk-" + UUID.randomUUID(), UUID.randomUUID(), merchant, Money.ofPaise(100));

        assertThatThrownBy(() -> refunds.create(command)).isInstanceOf(PaymentNotFoundException.class);
    }

    // ---- idempotency --------------------------------------------------------------------------

    @Test
    void aRepeatReturnsTheOriginalWithoutCallingTheProviderAgain() {
        Payment payment = pay(49_900);
        RefundCommand command = refund(payment, 10_000);
        RefundResult first = refunds.create(command);

        RefundResult repeat = refunds.create(command);

        assertThat(repeat.created()).isFalse();
        assertThat(repeat.refund().id()).isEqualTo(first.refund().id());
        assertThat(psp.refundCalls()).isEqualTo(1);
    }

    @Test
    void theSameKeyForADifferentAmountIsRejected() {
        Payment payment = pay(49_900);
        String key = "rk-" + UUID.randomUUID();
        refunds.create(refundWithKey(key, payment, 10_000));

        assertThatThrownBy(() -> refunds.create(refundWithKey(key, payment, 5_000)))
                .isInstanceOf(IdempotencyKeyMismatchException.class);
    }

    @Test
    void theSameKeyRacedByManyThreadsCreatesExactlyOneRefund() throws Exception {
        Payment payment = pay(49_900);
        // Slow enough that the other threads arrive while the first is still calling the provider.
        psp.refundingBy(() -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new RefundOutcome.Refunded("refund-ref");
        });
        RefundCommand command = refund(payment, 10_000);

        List<RefundResult> results = Concurrently.run(16, () -> refunds.create(command));

        assertThat(results).filteredOn(RefundResult::created).hasSize(1);
        assertThat(results.stream().map(r -> r.refund().id()).distinct()).hasSize(1);
        assertThat(psp.refundCalls()).isEqualTo(1);
    }

    // ---- concurrency --------------------------------------------------------------------------

    @Test
    void concurrentRefundsNeverAddUpToMoreThanThePayment() throws Exception {
        Payment payment = pay(80_000);
        AtomicInteger keys = new AtomicInteger();

        List<String> outcomes = Concurrently.run(16, () -> {
            try {
                refunds.create(refundWithKey("race-" + payment.id() + "-" + keys.incrementAndGet(), payment, 10_000));
                return "refunded";
            } catch (RefundNotAllowedException e) {
                return "refused";
            }
        });

        assertThat(outcomes).filteredOn("refunded"::equals).hasSize(8);
        assertThat(outcomes).filteredOn("refused"::equals).hasSize(8);
        long total = jdbc.sql("SELECT COALESCE(SUM(amount_paise), 0) FROM refunds WHERE payment_id = :id AND status = 'SUCCEEDED'")
                .param("id", payment.id()).query(Long.class).single();
        assertThat(total).isEqualTo(80_000);
    }

    // ---- a provider that is down ---------------------------------------------------------------

    @Test
    void aProviderThatIsDownLeavesTheRefundPendingAndKeepsItsShareReserved() {
        Payment payment = pay(49_900);
        psp.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));

        RefundResult result = refunds.create(refund(payment, 49_900));

        assertThat(result.created()).isTrue();
        assertThat(result.refund().status()).isEqualTo(RefundStatus.PENDING);
        assertThat(lastError(result.refund().id())).isEqualTo("HTTP 503");
        assertThat(outboxRowsFor(result.refund().id())).isZero(); // nothing to tell the ledger until it has succeeded
        // Even while pending, the whole payment is spoken for.
        assertThatThrownBy(() -> refunds.create(refund(payment, 1))).isInstanceOf(RefundNotAllowedException.class);
    }

    @Test
    void aPendingRefundIsRetriedWithBackoffUntilTheProviderRecovers() {
        Payment payment = pay(49_900);
        psp.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));
        UUID refundId = refunds.create(refund(payment, 10_000)).refund().id();

        processor.runOnce(Instant.now()); // the backoff has not elapsed, so it is not due
        assertThat(psp.refundCalls()).isEqualTo(1);

        psp.refundingWith(new RefundOutcome.Refunded("refund-ref"));
        processor.runOnce(later());

        assertThat(psp.refundCalls()).isEqualTo(2);
        assertThat(stored(refundId).status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(stored(refundId).feeRefund()).isEqualTo(Money.ofPaise(200));
        assertThat(outboxRowsFor(refundId)).isEqualTo(1);
    }

    @Test
    void aRefundThatIsAlreadySettledIsNotProcessedAgain() {
        Payment payment = pay(49_900);
        UUID refundId = refunds.create(refund(payment, 10_000)).refund().id();

        processor.runOnce(later());

        assertThat(psp.refundCalls()).isEqualTo(1);
        assertThat(outboxRowsFor(refundId)).isEqualTo(1);
    }

    @Test
    void aRefusedRefundFailsForGoodAndReleasesItsShare() {
        Payment payment = pay(49_900);
        psp.refundingWith(new RefundOutcome.Rejected("EXCEEDS_CHARGE"));

        Refund failed = refunds.create(refund(payment, 49_900)).refund();

        assertThat(failed.status()).isEqualTo(RefundStatus.FAILED);
        assertThat(failed.failureReason()).contains("EXCEEDS_CHARGE");
        assertThat(outboxRowsFor(failed.id())).isZero();

        // The failed refund no longer holds its share, so the whole payment can be refunded again.
        psp.refundingWith(new RefundOutcome.Refunded("refund-ref"));
        assertThat(refunds.create(refund(payment, 49_900)).refund().status()).isEqualTo(RefundStatus.SUCCEEDED);
    }

    @Test
    void theFeeShareStaysExactWhenAnEarlierRefundFailsAndIsReplaced() {
        Payment payment = pay(12_345);
        psp.refundingWith(new RefundOutcome.Rejected("DECLINED_BY_BANK"));
        refunds.create(refund(payment, 4_000)); // fails, so it must leave no mark on the fee arithmetic

        psp.refundingWith(new RefundOutcome.Refunded("refund-ref"));
        refunds.create(refund(payment, 6_000));
        refunds.create(refund(payment, 6_345));

        long feeReturned = jdbc.sql("SELECT SUM(fee_refund_paise) FROM refunds WHERE payment_id = :id AND status = 'SUCCEEDED'")
                .param("id", payment.id()).query(Long.class).single();
        assertThat(feeReturned).isEqualTo(247);
    }

    @Test
    void aBatchSkipsAProviderThatIsDownButStillServesTheHealthyOnes() {
        ScriptedProvider down = newPsp();
        ScriptedProvider healthy = newPsp();
        Payment atDownFirst = pay(down, 10_000);
        Payment atDownSecond = pay(down, 10_000);
        Payment atHealthy = pay(healthy, 10_000);
        directory.use(down, healthy);
        down.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));
        healthy.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));
        UUID downFirst = refunds.create(refund(atDownFirst, 5_000)).refund().id();
        UUID downSecond = refunds.create(refund(atDownSecond, 5_000)).refund().id();
        UUID healthyOne = refunds.create(refund(atHealthy, 5_000)).refund().id();
        healthy.refundingWith(new RefundOutcome.Refunded("refund-ref"));

        processor.runOnce(later());

        assertThat(down.refundCalls()).isEqualTo(3); // two first attempts, then one probe: not a call per refund
        assertThat(stored(downFirst).status()).isEqualTo(RefundStatus.PENDING);
        assertThat(stored(downSecond).status()).isEqualTo(RefundStatus.PENDING);
        assertThat(List.of(lastError(downFirst), lastError(downSecond)))
        .containsExactlyInAnyOrder(
                "HTTP 503",
                "skipped: provider unavailable");
        assertThat(stored(healthyOne).status()).isEqualTo(RefundStatus.SUCCEEDED);
    }

    @Test
    void aRefundWhoseProviderIsNoLongerConfiguredStaysPendingAndSaysWhy() {
        Payment payment = pay(49_900);
        psp.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));
        UUID refundId = refunds.create(refund(payment, 10_000)).refund().id();
        directory.use(newPsp()); // psp is gone from the configuration

        processor.runOnce(later());

        assertThat(stored(refundId).status()).isEqualTo(RefundStatus.PENDING);
        assertThat(lastError(refundId)).contains("not configured");
        assertThat(psp.refundCalls()).isEqualTo(1);
    }

    @Test
    void aRefundIsNeverGivenUpOn() {
        Payment payment = pay(49_900);
        psp.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));
        UUID refundId = refunds.create(refund(payment, 10_000)).refund().id();

        Instant when = Instant.now();
        for (int run = 0; run < 30; run++) {
            when = when.plus(Duration.ofHours(1));
            processor.runOnce(when);
        }

        assertThat(stored(refundId).status()).isEqualTo(RefundStatus.PENDING);
        assertThat(psp.refundCalls()).isGreaterThan(25);
    }

    // ---- reading ------------------------------------------------------------------------------

    @Test
    void aPaymentsRefundsAreListedOldestFirst() {
        Payment payment = pay(49_900);
        UUID first = refunds.create(refund(payment, 1_000)).refund().id();
        UUID second = refunds.create(refund(payment, 2_000)).refund().id();

        assertThat(refunds.listFor(payment.id())).extracting(Refund::id).containsExactly(first, second);
        assertThat(refunds.get(first).amount()).isEqualTo(Money.ofPaise(1_000));
    }

    @Test
    void listingTheRefundsOfAnUnknownPaymentIsNotFound() {
        assertThatThrownBy(() -> refunds.listFor(UUID.randomUUID())).isInstanceOf(PaymentNotFoundException.class);
        assertThatThrownBy(() -> refunds.get(UUID.randomUUID())).isInstanceOf(RefundNotFoundException.class);
    }
}