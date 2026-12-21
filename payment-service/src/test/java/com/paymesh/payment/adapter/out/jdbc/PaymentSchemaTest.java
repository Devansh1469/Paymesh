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

/** Raw SQL on purpose: these guards must hold even when the Java domain layer is bypassed. */
class PaymentSchemaTest extends PostgresTestSupport {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate tx;

    @Test
    void succeededPaymentWithoutAProviderIsRejected() {
        assertThatThrownBy(() -> insertPayment(UUID.randomUUID(), "SUCCEEDED", null, null))
                .hasStackTraceContaining("payments_provider_iff_succeeded");
    }

    @Test
    void failedPaymentWithoutAReasonIsRejected() {
        assertThatThrownBy(() -> insertPayment(UUID.randomUUID(), "FAILED", null, null))
                .hasStackTraceContaining("payments_reason_iff_failed");
    }

    @Test
    void sameKeyForTheSameMerchantIsRejected() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        insertPayment(first, "PROCESSING", null, null);
        insertPayment(second, "PROCESSING", null, null);
        String merchant = "m-" + UUID.randomUUID();
        insertKey(merchant, "k-1", first);

        assertThatThrownBy(() -> insertKey(merchant, "k-1", second)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void keyWithoutAPaymentIsRejectedAtCommit() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> insertKey("m-x", "k-x", UUID.randomUUID())))
                .hasStackTraceContaining("idempotency_payment_fk");
    }

    private void insertPayment(UUID id, String status, String provider, String reason) {
        jdbc.sql("""
                        INSERT INTO payments (id, merchant_id, amount_paise, method, status, provider,
                                              failure_reason, created_at, updated_at)
                        VALUES (:id, 'm-1', 100, 'UPI', :status, :provider, :reason, :at, :at)
                        """)
                .param("id", id)
                .param("status", status)
                .param("provider", provider)
                .param("reason", reason)
                .param("at", OffsetDateTime.now())
                .update();
    }

    private void insertKey(String merchant, String key, UUID paymentId) {
        jdbc.sql("""
                        INSERT INTO idempotency_keys (merchant_id, idem_key, request_hash, payment_id, created_at)
                        VALUES (:merchant, :key, :hash, :paymentId, :at)
                        """)
                .param("merchant", merchant)
                .param("key", key)
                .param("hash", "0".repeat(64))
                .param("paymentId", paymentId)
                .param("at", OffsetDateTime.now())
                .update();
    }
}