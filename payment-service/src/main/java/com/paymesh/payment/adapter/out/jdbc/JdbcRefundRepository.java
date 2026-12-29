package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.refund.ClaimedRefund;
import com.paymesh.payment.domain.refund.Refund;
import com.paymesh.payment.domain.refund.RefundRepository;
import com.paymesh.payment.domain.refund.RefundStats;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcRefundRepository implements RefundRepository {

    private static final int MAX_ERROR_LENGTH = 255;

    private static final String COLUMNS = """
            id, payment_id, merchant_id, provider, charge_reference, amount_paise, status, psp_reference,
            fee_refund_paise, failure_reason, created_at, updated_at
            """;

    private final JdbcClient jdbc;

    JdbcRefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insertPending(Refund r, Instant leaseUntil) {
        jdbc.sql("""
                        INSERT INTO refunds (id, payment_id, merchant_id, provider, charge_reference, amount_paise,
                                             status, attempts, next_attempt_at, created_at, updated_at)
                        VALUES (:id, :paymentId, :merchantId, :provider, :chargeReference, :amount,
                                'PENDING', 1, :leaseUntil, :createdAt, :updatedAt)
                        """)
                .param("id", r.id())
                .param("paymentId", r.paymentId())
                .param("merchantId", r.merchantId())
                .param("provider", r.provider())
                .param("chargeReference", r.chargeReference())
                .param("amount", r.amount().paise())
                .param("leaseUntil", Timestamps.toDb(leaseUntil))
                .param("createdAt", Timestamps.toDb(r.createdAt()))
                .param("updatedAt", Timestamps.toDb(r.updatedAt()))
                .update();
    }

    @Override
    public Optional<Refund> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM refunds WHERE id = :id")
                .param("id", id)
                .query(JdbcRefundRepository::map)
                .optional();
    }

    @Override
    public List<Refund> findByPaymentId(UUID paymentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM refunds WHERE payment_id = :id ORDER BY created_at, id")
                .param("id", paymentId)
                .query(JdbcRefundRepository::map)
                .list();
    }

    @Override
    public long reservedFor(UUID paymentId) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(amount_paise), 0) FROM refunds
                         WHERE payment_id = :id AND status IN ('PENDING', 'SUCCEEDED')
                        """)
                .param("id", paymentId)
                .query(Long.class)
                .single();
    }

    @Override
    public long refundedFor(UUID paymentId) {
        return jdbc.sql("SELECT COALESCE(SUM(amount_paise), 0) FROM refunds WHERE payment_id = :id AND status = 'SUCCEEDED'")
                .param("id", paymentId)
                .query(Long.class)
                .single();
    }

    /** Same claim-and-lease statement as the outbox: committed before any provider is called. */
    @Override
    public List<ClaimedRefund> claimDue(Instant now, Duration lease, int limit) {
        return jdbc.sql("""
                        UPDATE refunds
                           SET next_attempt_at = :leaseUntil, attempts = attempts + 1
                         WHERE id IN (SELECT id FROM refunds
                                       WHERE status = 'PENDING' AND next_attempt_at <= :now
                                       ORDER BY next_attempt_at, id
                                       LIMIT :limit
                                         FOR UPDATE SKIP LOCKED)
                     RETURNING %s, attempts
                        """.formatted(COLUMNS))
                .param("leaseUntil", Timestamps.toDb(now.plus(lease)))
                .param("now", Timestamps.toDb(now))
                .param("limit", limit)
                .query((rs, rowNum) -> new ClaimedRefund(map(rs, rowNum), rs.getInt("attempts")))
                .list();
    }

    @Override
    public boolean settle(Refund previous, Refund next) {
        if (!previous.id().equals(next.id())) {
            throw new IllegalArgumentException("previous and next must be the same refund");
        }
        return jdbc.sql("""
                        UPDATE refunds
                           SET status = :status, psp_reference = :pspReference, fee_refund_paise = :fee,
                               failure_reason = :reason, next_attempt_at = NULL, last_error = NULL,
                               updated_at = :updatedAt
                         WHERE id = :id AND status = 'PENDING'
                        """)
                .param("status", next.status().name())
                .param("pspReference", next.pspReference())
                .param("fee", next.feeRefund() == null ? null : next.feeRefund().paise())
                .param("reason", next.failureReason())
                .param("updatedAt", Timestamps.toDb(next.updatedAt()))
                .param("id", next.id())
                .update() == 1;
    }

    @Override
    public void reschedule(UUID id, Instant nextAttemptAt, String error) {
        jdbc.sql("UPDATE refunds SET next_attempt_at = :next, last_error = :error WHERE id = :id AND status = 'PENDING'")
                .param("next", Timestamps.toDb(nextAttemptAt))
                .param("error", error == null || error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH))
                .param("id", id)
                .update();
    }

    @Override
    public RefundStats stats() {
        return jdbc.sql("""
                        SELECT count(*) AS pending, min(created_at) AS oldest
                          FROM refunds WHERE status = 'PENDING'
                        """)
                .query((rs, rowNum) -> {
                    OffsetDateTime oldest = rs.getObject("oldest", OffsetDateTime.class);
                    return new RefundStats(rs.getLong("pending"), oldest == null ? null : oldest.toInstant());
                })
                .single();
    }

    private static Refund map(ResultSet rs, int rowNum) throws SQLException {
        Long fee = rs.getObject("fee_refund_paise", Long.class);
        // Goes through the constructor, so a corrupt row fails loudly instead of loading.
        return new Refund(
                rs.getObject("id", UUID.class),
                rs.getObject("payment_id", UUID.class),
                rs.getString("merchant_id"),
                rs.getString("provider"),
                rs.getString("charge_reference"),
                Money.ofPaise(rs.getLong("amount_paise")),
                RefundStatus.valueOf(rs.getString("status")),
                rs.getString("psp_reference"),
                fee == null ? null : Money.ofPaise(fee),
                rs.getString("failure_reason"),
                Timestamps.fromDb(rs, "created_at"),
                Timestamps.fromDb(rs, "updated_at"));
    }
}