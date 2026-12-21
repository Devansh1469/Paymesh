package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.IdempotencyRecord;
import com.paymesh.payment.domain.IdempotencyRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcIdempotencyRepository implements IdempotencyRepository {

    private final JdbcClient jdbc;

    JdbcIdempotencyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * A single statement decides the race. Under concurrency the losing INSERT waits for the
     * winner's commit, then does nothing and reports false.
     */
    @Override
    public boolean claim(IdempotencyRecord r) {
        return jdbc.sql("""
                        INSERT INTO idempotency_keys (merchant_id, idem_key, request_hash, payment_id, created_at)
                        VALUES (:merchantId, :key, :hash, :paymentId, :createdAt)
                        ON CONFLICT (merchant_id, idem_key) DO NOTHING
                        """)
                .param("merchantId", r.merchantId())
                .param("key", r.key())
                .param("hash", r.requestHash())
                .param("paymentId", r.paymentId())
                .param("createdAt", Timestamps.toDb(r.createdAt()))
                .update() == 1;
    }

    @Override
    public Optional<IdempotencyRecord> find(String merchantId, String key) {
        return jdbc.sql("""
                        SELECT merchant_id, idem_key, request_hash, payment_id, created_at
                          FROM idempotency_keys WHERE merchant_id = :merchantId AND idem_key = :key
                        """)
                .param("merchantId", merchantId)
                .param("key", key)
                .query((rs, rowNum) -> new IdempotencyRecord(
                        rs.getString("merchant_id"),
                        rs.getString("idem_key"),
                        rs.getString("request_hash"),
                        rs.getObject("payment_id", UUID.class),
                        Timestamps.fromDb(rs, "created_at")))
                .optional();
    }
}