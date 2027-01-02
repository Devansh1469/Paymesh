package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentRepository;
import com.paymesh.payment.domain.PaymentStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPaymentRepository implements PaymentRepository {

    private final JdbcClient jdbc;

    JdbcPaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Payment p) {
        jdbc.sql("""
                        INSERT INTO payments (id, merchant_id, amount_paise, method, status, provider,
                                              failure_reason, created_at, updated_at)
                        VALUES (:id, :merchantId, :amount, :method, :status, :provider, :reason, :createdAt, :updatedAt)
                        """)
                .param("id", p.id())
                .param("merchantId", p.merchantId())
                .param("amount", p.amount().paise())
                .param("method", p.method().name())
                .param("status", p.status().name())
                .param("provider", p.provider())
                .param("reason", p.failureReason())
                .param("createdAt", Timestamps.toDb(p.createdAt()))
                .param("updatedAt", Timestamps.toDb(p.updatedAt()))
                .update();
    }

    /**
     * Optimistic locking by state: transitions only move forward, so the status the caller
     * last saw is a sufficient version. No separate version column to maintain.
     */
    @Override
    public void update(Payment previous, Payment next) {
        if (!previous.id().equals(next.id())) {
            throw new IllegalArgumentException("previous and next must be the same payment");
        }
        int updated = jdbc.sql("""
                        UPDATE payments
                           SET status = :status, provider = :provider, failure_reason = :reason, updated_at = :updatedAt
                         WHERE id = :id AND status = :expected
                        """)
                .param("status", next.status().name())
                .param("provider", next.provider())
                .param("reason", next.failureReason())
                .param("updatedAt", Timestamps.toDb(next.updatedAt()))
                .param("id", next.id())
                .param("expected", previous.status().name())
                .update();
        if (updated == 0) {
            throw new IllegalStateException(
                    "payment %s is no longer %s (modified concurrently)".formatted(next.id(), previous.status()));
        }
    }

    @Override
    public Optional<Payment> findById(UUID id) {
        return jdbc.sql("""
                        SELECT id, merchant_id, amount_paise, method, status, provider, failure_reason,
                               created_at, updated_at
                          FROM payments WHERE id = :id
                        """)
                .param("id", id)
                .query(JdbcPaymentRepository::map)
                .optional();
    }

    private static Payment map(ResultSet rs, int rowNum) throws SQLException {
        // Goes through the constructor, so a corrupt row fails loudly instead of loading.
        return new Payment(
                rs.getObject("id", UUID.class),
                rs.getString("merchant_id"),
                Money.ofPaise(rs.getLong("amount_paise")),
                PaymentMethod.valueOf(rs.getString("method")),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("provider"),
                rs.getString("failure_reason"),
                Timestamps.fromDb(rs, "created_at"),
                Timestamps.fromDb(rs, "updated_at"));
    }

    @Override
    public Optional<Payment> lockById(UUID id) {
        return jdbc.sql("""
                        SELECT id, merchant_id, amount_paise, method, status, provider, failure_reason,
                               created_at, updated_at
                          FROM payments WHERE id = :id FOR UPDATE
                        """)
                .param("id", id)
                .query(JdbcPaymentRepository::map)
                .optional();
    }

    @Override
    public List<Payment> findProcessingBefore(Instant cutoff, int limit) {
        return jdbc.sql("""
                        SELECT id, merchant_id, amount_paise, method, status, provider, failure_reason,
                               created_at, updated_at
                          FROM payments
                         WHERE status = 'PROCESSING' AND updated_at < :cutoff
                         ORDER BY updated_at
                         LIMIT :limit
                        """)
                .param("cutoff", Timestamps.toDb(cutoff))
                .param("limit", limit)
                .query(JdbcPaymentRepository::map)
                .list();
    }
}