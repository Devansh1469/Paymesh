package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.AttemptOutcome;
import com.paymesh.payment.domain.PaymentAttempt;
import com.paymesh.payment.domain.PaymentAttemptRepository;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPaymentAttemptRepository implements PaymentAttemptRepository {

    private final JdbcClient jdbc;

    JdbcPaymentAttemptRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(PaymentAttempt a) {
        jdbc.sql("""
                        INSERT INTO payment_attempts (payment_id, attempt_number, provider, outcome, detail,
                                                      latency_millis, created_at)
                        VALUES (:paymentId, :number, :provider, :outcome, :detail, :latency, :createdAt)
                        """)
                .param("paymentId", a.paymentId())
                .param("number", a.attemptNumber())
                .param("provider", a.provider())
                .param("outcome", a.outcome().name())
                .param("detail", a.detail())
                .param("latency", a.latencyMillis())
                .param("createdAt", Timestamps.toDb(a.createdAt()))
                .update();
    }

    @Override
    public List<PaymentAttempt> findByPaymentId(UUID paymentId) {
        return jdbc.sql("""
                        SELECT payment_id, attempt_number, provider, outcome, detail, latency_millis, created_at
                          FROM payment_attempts WHERE payment_id = :id ORDER BY attempt_number
                        """)
                .param("id", paymentId)
                .query((rs, rowNum) -> new PaymentAttempt(
                        rs.getObject("payment_id", UUID.class),
                        rs.getInt("attempt_number"),
                        rs.getString("provider"),
                        AttemptOutcome.valueOf(rs.getString("outcome")),
                        rs.getString("detail"),
                        rs.getLong("latency_millis"),
                        Timestamps.fromDb(rs, "created_at")))
                .list();
    }

    @Override
    public Optional<PaymentAttempt> findApproval(UUID paymentId) {
        return jdbc.sql("""
                        SELECT payment_id, attempt_number, provider, outcome, detail, latency_millis, created_at
                          FROM payment_attempts
                         WHERE payment_id = :id AND outcome = 'APPROVED'
                         ORDER BY attempt_number LIMIT 1
                        """)
                .param("id", paymentId)
                .query((rs, rowNum) -> new PaymentAttempt(
                        rs.getObject("payment_id", UUID.class),
                        rs.getInt("attempt_number"),
                        rs.getString("provider"),
                        AttemptOutcome.valueOf(rs.getString("outcome")),
                        rs.getString("detail"),
                        rs.getLong("latency_millis"),
                        Timestamps.fromDb(rs, "created_at")))
                .optional();
    }
}