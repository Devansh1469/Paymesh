package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.PostgresTestSupport;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class RefundSchemaTest extends PostgresTestSupport {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate tx;

    private UUID payment(long paise) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO payments (id, merchant_id, amount_paise, method, status, provider, created_at, updated_at)
                        VALUES (:id, 'm-1', :paise, 'UPI', 'SUCCEEDED', 'alpha', :at, :at)
                        """)
                .param("id", id).param("paise", paise).param("at", OffsetDateTime.now()).update();
        return id;
    }

    private void insertRefund(UUID id, UUID paymentId, long paise, String status, String pspReference, Long fee, String reason, boolean due) {
        jdbc.sql("""
                        INSERT INTO refunds (id, payment_id, merchant_id, provider, charge_reference, amount_paise, status,
                                             psp_reference, fee_refund_paise, failure_reason, next_attempt_at, created_at, updated_at)
                        VALUES (:id, :paymentId, 'm-1', 'alpha', 'charge', :paise, :status,
                                :pspReference, :fee, :reason, :nextAttempt, :at, :at)
                        """)
                .param("id", id).param("paymentId", paymentId).param("paise", paise).param("status", status)
                .param("pspReference", pspReference).param("fee", fee).param("reason", reason)
                .param("nextAttempt", due ? OffsetDateTime.now() : null)
                .param("at", OffsetDateTime.now())
                .update();
    }

    private void insertPending(UUID paymentId, long paise) {
        insertRefund(UUID.randomUUID(), paymentId, paise, "PENDING", null, null, null, true);
    }

    @Test
    void aSucceededRefundWithoutAProviderReferenceIsRejected() {
        UUID payment = payment(1_000);

        assertThatThrownBy(() -> insertRefund(UUID.randomUUID(), payment, 100, "SUCCEEDED", null, 0L, null, false))
                .hasStackTraceContaining("refunds_reference_iff_succeeded");
    }

    @Test
    void aSucceededRefundWithoutAFeeShareIsRejected() {
        UUID payment = payment(1_000);

        assertThatThrownBy(() -> insertRefund(UUID.randomUUID(), payment, 100, "SUCCEEDED", "ref", null, null, false))
                .hasStackTraceContaining("refunds_fee_iff_succeeded");
    }

    @Test
    void aFeeShareLargerThanTheRefundIsRejected() {
        UUID payment = payment(1_000);

        assertThatThrownBy(() -> insertRefund(UUID.randomUUID(), payment, 100, "SUCCEEDED", "ref", 101L, null, false))
                .hasStackTraceContaining("refunds_fee_within_refund");
    }

    @Test
    void aFailedRefundWithoutAReasonIsRejected() {
        UUID payment = payment(1_000);

        assertThatThrownBy(() -> insertRefund(UUID.randomUUID(), payment, 100, "FAILED", null, null, null, false))
                .hasStackTraceContaining("refunds_reason_iff_failed");
    }

    @Test
    void aPendingRefundMustBeDueAndASettledOneMustNot() {
        UUID payment = payment(1_000);

        assertThatThrownBy(() -> insertRefund(UUID.randomUUID(), payment, 100, "PENDING", null, null, null, false))
                .hasStackTraceContaining("refunds_due_iff_pending");
        assertThatThrownBy(() -> insertRefund(UUID.randomUUID(), payment, 100, "FAILED", null, null, "refused", true))
                .hasStackTraceContaining("refunds_due_iff_pending");
    }

    @Test
    void refundsThatAddUpToMoreThanThePaymentAreRejectedAtCommit() {
        UUID payment = payment(1_000);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    insertPending(payment, 600);
                    insertPending(payment, 600);
                }))
                .hasStackTraceContaining("exceed its amount");
    }

    @Test
    void refundsThatFitAreAccepted() {
        UUID payment = payment(1_000);

        tx.executeWithoutResult(status -> {
            insertPending(payment, 600);
            insertPending(payment, 400);
        });
    }

    @Test
    void aFailedRefundNoLongerCountsAgainstThePayment() {
        UUID payment = payment(1_000);
        UUID failed = UUID.randomUUID();
        insertRefund(failed, payment, 1_000, "FAILED", null, null, "refused", false);

        insertPending(payment, 1_000);
    }

    @Test
    void aKeyCannotBeUsedTwiceByTheSameMerchant() {
        UUID payment = payment(1_000);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        insertRefund(first, payment, 100, "PENDING", null, null, null, true);
        insertRefund(second, payment, 100, "PENDING", null, null, null, true);
        String merchant = "m-" + UUID.randomUUID();
        insertKey(merchant, "k-1", first);

        assertThatThrownBy(() -> insertKey(merchant, "k-1", second)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aKeyWithoutARefundIsRejectedAtCommit() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> insertKey("m-x", "k-x", UUID.randomUUID())))
                .hasStackTraceContaining("refund_idempotency_refund_fk");
    }

    // ---- the outbox now carries two kinds of row -----------------------------------------------

    private UUID succeededRefund(UUID payment) {
        UUID id = UUID.randomUUID();
        insertRefund(id, payment, 100, "SUCCEEDED", "ref", 2L, null, false);
        return id;
    }

    private void insertOutbox(String kind, UUID paymentId, Long fee, UUID refundId) {
        jdbc.sql("""
                        INSERT INTO ledger_outbox (kind, payment_id, fee_paise, refund_id, next_attempt_at, created_at)
                        VALUES (:kind, :paymentId, :fee, :refundId, :at, :at)
                        """)
                .param("kind", kind).param("paymentId", paymentId).param("fee", fee).param("refundId", refundId)
                .param("at", OffsetDateTime.now())
                .update();
    }

    @Test
    void aCaptureRowMustCarryAFeeAndNoRefund() {
        UUID payment = payment(1_000);
        UUID refund = succeededRefund(payment);

        assertThatThrownBy(() -> insertOutbox("CAPTURE", payment, null, null)).hasStackTraceContaining("ledger_outbox_shape");
        assertThatThrownBy(() -> insertOutbox("CAPTURE", payment, 20L, refund)).hasStackTraceContaining("ledger_outbox_shape");
    }

    @Test
    void aRefundRowMustCarryARefundAndNoFee() {
        UUID payment = payment(1_000);
        UUID refund = succeededRefund(payment);

        assertThatThrownBy(() -> insertOutbox("REFUND", payment, null, null)).hasStackTraceContaining("ledger_outbox_shape");
        assertThatThrownBy(() -> insertOutbox("REFUND", payment, 20L, refund)).hasStackTraceContaining("ledger_outbox_shape");
    }

    @Test
    void aPaymentHasOneCaptureRowButItsRefundsHaveTheirOwn() {
        UUID payment = payment(1_000);
        insertOutbox("CAPTURE", payment, 20L, null);
        insertOutbox("REFUND", payment, null, succeededRefund(payment));
        insertOutbox("REFUND", payment, null, succeededRefund(payment));

        assertThatThrownBy(() -> insertOutbox("CAPTURE", payment, 20L, null)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aRefundCanOnlyBeQueuedOnce() {
        UUID payment = payment(1_000);
        UUID refund = succeededRefund(payment);
        insertOutbox("REFUND", payment, null, refund);

        assertThatThrownBy(() -> insertOutbox("REFUND", payment, null, refund)).isInstanceOf(DuplicateKeyException.class);
    }

    private void insertKey(String merchant, String key, UUID refundId) {
        jdbc.sql("""
                        INSERT INTO refund_idempotency_keys (merchant_id, idem_key, request_hash, refund_id, created_at)
                        VALUES (:merchant, :key, :hash, :refundId, :at)
                        """)
                .param("merchant", merchant).param("key", key).param("hash", "0".repeat(64))
                .param("refundId", refundId).param("at", OffsetDateTime.now())
                .update();
    }
}