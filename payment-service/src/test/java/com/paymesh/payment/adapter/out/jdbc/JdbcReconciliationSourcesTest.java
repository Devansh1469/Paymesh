package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.events.LedgerReferences;
import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.reconciliation.AttemptState;
import com.paymesh.payment.domain.reconciliation.BreakSubject;
import com.paymesh.payment.domain.reconciliation.ChargeReferences;
import com.paymesh.payment.domain.reconciliation.ExpectedLedgerEntry;
import com.paymesh.payment.domain.reconciliation.OurCharge;
import com.paymesh.payment.domain.reconciliation.OurRefund;
import com.paymesh.payment.domain.reconciliation.ReconciliationSources;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class JdbcReconciliationSourcesTest extends PostgresTestSupport {

    @Autowired
    private ReconciliationSources sources;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private RefundRepository refunds;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcClient jdbc;

    private final String provider = "p-" + UUID.randomUUID().toString().substring(0, 8);
    private final Instant from = Instant.now().minus(Duration.ofHours(1));
    private final Instant to = Instant.now().plus(Duration.ofHours(1));

    private Payment succeededPayment(long paise) {
        Payment payment = Payment.create("m-" + UUID.randomUUID(), Money.ofPaise(paise), PaymentMethod.UPI, clock)
                .startProcessing(clock).succeed(provider, clock);
        payments.insert(payment);
        return payment;
    }

    private void attempt(Payment payment, int number, String outcome) {
        jdbc.sql("""
                        INSERT INTO payment_attempts (payment_id, attempt_number, provider, outcome, detail, latency_millis, created_at)
                        VALUES (:id, :number, :provider, :outcome, 'x', 1, :at)
                        """)
                .param("id", payment.id()).param("number", number).param("provider", provider).param("outcome", outcome)
                .param("at", OffsetDateTime.now()).update();
    }

    @Test
    void readsOurRecordOfEachChargeAttemptIncludingOnesWeNeverSaved() {
        Payment payment = succeededPayment(49_900);
        attempt(payment, 1, "UNAVAILABLE");
        attempt(payment, 2, "APPROVED");
        attempt(payment, 3, "DECLINED");
        String unrecorded = ChargeReferences.forAttempt(payment.id(), 4);
        String noPayment = ChargeReferences.forAttempt(UUID.randomUUID(), 1);

        Map<String, OurCharge> ours = sources.chargesFor(List.of(
                ChargeReferences.forAttempt(payment.id(), 1), ChargeReferences.forAttempt(payment.id(), 2),
                ChargeReferences.forAttempt(payment.id(), 3), unrecorded, noPayment, "ghost-1"));

        assertThat(ours.get(ChargeReferences.forAttempt(payment.id(), 1)).state()).isEqualTo(AttemptState.UNAVAILABLE);
        assertThat(ours.get(ChargeReferences.forAttempt(payment.id(), 2)).state()).isEqualTo(AttemptState.APPROVED);
        assertThat(ours.get(ChargeReferences.forAttempt(payment.id(), 3)).state()).isEqualTo(AttemptState.DECLINED);
        assertThat(ours.get(unrecorded).state()).isEqualTo(AttemptState.UNRECORDED);
        assertThat(ours.get(unrecorded).recordedAt()).isNull();
        assertThat(ours.get(unrecorded).paymentAmount()).isEqualTo(Money.ofPaise(49_900));
        assertThat(ours).doesNotContainKeys(noPayment, "ghost-1");
    }

    @Test
    void approvedAttemptsAreFilteredByProviderOutcomeAndWindow() {
        Payment payment = succeededPayment(100);
        attempt(payment, 1, "UNAVAILABLE");
        attempt(payment, 2, "APPROVED");

        assertThat(sources.approvedAttempts(provider, from, to)).singleElement().satisfies(a -> {
            assertThat(a.reference()).isEqualTo(ChargeReferences.forAttempt(payment.id(), 2));
            assertThat(a.paymentAmount()).isEqualTo(Money.ofPaise(100));
        });
        assertThat(sources.approvedAttempts(provider, to, to.plusSeconds(60))).isEmpty();
        assertThat(sources.approvedAttempts(provider + "x", from, to)).isEmpty();
    }

    @Test
    void refundsAreReadByIdAndReversalsByTheirReference() {
        Payment payment = succeededPayment(10_000);
        Refund refund = Refund.create(UUID.randomUUID(), payment, "charge-ref", Money.ofPaise(4_000), clock);
        refunds.insertPending(refund, clock.instant().plusSeconds(30));
        UUID breakId = insertBreakAndReversal(4_000);

        Map<String, OurRefund> ours = sources.refundsFor(List.of(refund.id().toString(), "reversal:" + breakId, UUID.randomUUID().toString(), "junk"));

        assertThat(ours.get(refund.id().toString())).satisfies(r -> {
            assertThat(r.status()).isEqualTo(RefundStatus.PENDING);
            assertThat(r.reversal()).isFalse();
        });
        assertThat(ours.get("reversal:" + breakId)).satisfies(r -> {
            assertThat(r.status()).isEqualTo(RefundStatus.SUCCEEDED);
            assertThat(r.reversal()).isTrue();
            assertThat(r.amount()).isEqualTo(Money.ofPaise(4_000));
        });
        assertThat(ours).hasSize(2);
    }

    @Test
    void succeededRefundsIncludeReversalsButNotPendingOnes() {
        Payment payment = succeededPayment(10_000);
        Refund done = Refund.create(UUID.randomUUID(), payment, "charge-ref", Money.ofPaise(1_000), clock);
        Refund waiting = Refund.create(UUID.randomUUID(), payment, "charge-ref", Money.ofPaise(2_000), clock);
        refunds.insertPending(done, clock.instant().plusSeconds(30));
        refunds.insertPending(waiting, clock.instant().plusSeconds(30));
        refunds.settle(done, done.succeed("simref", Money.ofPaise(0), clock));
        UUID breakId = insertBreakAndReversal(3_000);

        assertThat(sources.succeededRefunds(provider, from, to)).extracting(OurRefund::reference)
                .containsExactlyInAnyOrder(done.id().toString(), "reversal:" + breakId);
    }

    @Test
    void theLedgerIsOnlyExpectedToHoldSuccessesThatAreOldEnough() {
        Payment payment = succeededPayment(49_900);

        List<ExpectedLedgerEntry> old = sources.expectedInLedger(provider, from, to, Instant.now().plusSeconds(60));
        List<ExpectedLedgerEntry> young = sources.expectedInLedger(provider, from, to, Instant.now().minusSeconds(3_600));

        assertThat(old).singleElement().satisfies(e -> {
            assertThat(e.subject()).isEqualTo(BreakSubject.CHARGE);
            assertThat(e.ledgerReference()).isEqualTo(LedgerReferences.capture(payment.id()));
            assertThat(e.amount()).isEqualTo(Money.ofPaise(49_900));
        });
        assertThat(young).isEmpty();
    }

    /** Inserts a break and its reversal directly, the way resolving one would. */
    private UUID insertBreakAndReversal(long paise) {
        UUID fileId = UUID.randomUUID();
        UUID breakId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO settlement_files (id, provider, window_from, window_to, generated_at, checksum, line_count,
                                                      charge_total_paise, refund_total_paise, imported_at)
                        VALUES (:id, :provider, :from, :to, :at, :checksum, 0, 0, 0, :at)
                        """)
                .param("id", fileId).param("provider", provider).param("from", OffsetDateTime.now().minusDays(1))
                .param("to", OffsetDateTime.now()).param("at", OffsetDateTime.now()).param("checksum", fileId.toString().replace("-", "") + "0".repeat(32))
                .update();
        jdbc.sql("""
                        INSERT INTO reconciliation_breaks (id, break_key, provider, subject, type, reference, detail, window_from, window_to,
                                                           file_id, first_seen_at, last_seen_at)
                        VALUES (:id, :key, :provider, 'CHARGE', 'UNCONFIRMED', :ref, 'test', :from, :to, :file, :at, :at)
                        """)
                .param("id", breakId).param("key", "k-" + breakId).param("provider", provider).param("ref", "r-" + breakId)
                .param("from", OffsetDateTime.now().minusDays(1)).param("to", OffsetDateTime.now()).param("file", fileId)
                .param("at", OffsetDateTime.now()).update();
        jdbc.sql("""
                        INSERT INTO provider_reversals (reference, break_id, provider, psp_charge_reference, psp_reference, amount_paise, created_at)
                        VALUES (:ref, :id, :provider, 'sim_x', 'simref_x', :paise, :at)
                        """)
                .param("ref", "reversal:" + breakId).param("id", breakId).param("provider", provider).param("paise", paise)
                .param("at", OffsetDateTime.now()).update();
        return breakId;
    }
}