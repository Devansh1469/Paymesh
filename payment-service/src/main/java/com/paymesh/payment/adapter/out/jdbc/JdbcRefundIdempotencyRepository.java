package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.refund.RefundIdempotencyRecord;
import com.paymesh.payment.domain.refund.RefundIdempotencyRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcRefundIdempotencyRepository implements RefundIdempotencyRepository {

    private final JdbcClient jdbc;

    JdbcRefundIdempotencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A single statement decides the race: the loser waits for the winner's commit, then reports false. */
    @Override
    public boolean claim(RefundIdempotencyRecord r) {
        return jdbc.sql("""
                        INSERT INTO refund_idempotency_keys (merchant_id, idem_key, request_hash, refund_id, created_at)
                        VALUES (:merchantId, :key, :hash, :refundId, :createdAt)
                        ON CONFLICT (merchant_id, idem_key) DO NOTHING
                        """)
                .param("merchantId", r.merchantId())
                .param("key", r.key())
                .param("hash", r.requestHash())
                .param("refundId", r.refundId())
                .param("createdAt", Timestamps.toDb(r.createdAt()))
                .update() == 1;
    }

    @Override
    public Optional<RefundIdempotencyRecord> find(String merchantId, String key) {
        return jdbc.sql("""
                        SELECT merchant_id, idem_key, request_hash, refund_id, created_at
                          FROM refund_idempotency_keys WHERE merchant_id = :merchantId AND idem_key = :key
                        """)
                .param("merchantId", merchantId)
                .param("key", key)
                .query((rs, rowNum) -> new RefundIdempotencyRecord(
                        rs.getString("merchant_id"),
                        rs.getString("idem_key"),
                        rs.getString("request_hash"),
                        rs.getObject("refund_id", UUID.class),
                        Timestamps.fromDb(rs, "created_at")))
                .optional();
    }
}