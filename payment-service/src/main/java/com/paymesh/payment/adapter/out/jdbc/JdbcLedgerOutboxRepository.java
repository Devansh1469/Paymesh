package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.ledger.OutboxItem;
import com.paymesh.payment.domain.ledger.OutboxStats;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcLedgerOutboxRepository implements LedgerOutboxRepository {

    private static final int MAX_ERROR_LENGTH = 255;

    private final JdbcClient jdbc;

    JdbcLedgerOutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void enqueue(UUID paymentId, Money fee, Instant now) {
        jdbc.sql("""
                        INSERT INTO ledger_outbox (kind, payment_id, fee_paise, next_attempt_at, created_at)
                        VALUES ('CAPTURE', :paymentId, :fee, :now, :now)
                        """)
                .param("paymentId", paymentId)
                .param("fee", fee.paise())
                .param("now", Timestamps.toDb(now))
                .update();
    }

    @Override
    public void enqueueRefund(UUID refundId, UUID paymentId, Instant now) {
        jdbc.sql("""
                        INSERT INTO ledger_outbox (kind, payment_id, refund_id, next_attempt_at, created_at)
                        VALUES ('REFUND', :paymentId, :refundId, :now, :now)
                        """)
                .param("paymentId", paymentId)
                .param("refundId", refundId)
                .param("now", Timestamps.toDb(now))
                .update();
    }

    @Override
    public Optional<Money> captureFee(UUID paymentId) {
        return jdbc.sql("SELECT fee_paise FROM ledger_outbox WHERE kind = 'CAPTURE' AND payment_id = :id")
                .param("id", paymentId)
                .query(Long.class)
                .optional()
                .map(Money::ofPaise);
    }

    /**
     * One statement claims and commits before any remote call is made. SKIP LOCKED lets
     * concurrent relays take different rows instead of queueing behind each other, and the
     * lease (next_attempt_at pushed forward) covers a relay that dies mid-delivery.
     */
    @Override
    public List<OutboxItem> claimDue(Instant now, Duration lease, int limit) {
        return jdbc.sql("""
                        UPDATE ledger_outbox
                           SET next_attempt_at = :leaseUntil, attempts = attempts + 1
                         WHERE id IN (SELECT id FROM ledger_outbox
                                       WHERE status = 'PENDING' AND next_attempt_at <= :now
                                       ORDER BY id
                                       LIMIT :limit
                                         FOR UPDATE SKIP LOCKED)
                     RETURNING id, kind, payment_id, refund_id, fee_paise, attempts
                        """)
                .param("leaseUntil", Timestamps.toDb(now.plus(lease)))
                .param("now", Timestamps.toDb(now))
                .param("limit", limit)
                .query((rs, rowNum) -> {
                    long id = rs.getLong("id");
                    UUID paymentId = rs.getObject("payment_id", UUID.class);
                    int attempts = rs.getInt("attempts");
                    String kind = rs.getString("kind");
                    return switch (kind) {
                        case "CAPTURE" -> (OutboxItem) new OutboxItem.CaptureDelivery(
                                id, paymentId, Money.ofPaise(rs.getLong("fee_paise")), attempts);
                        case "REFUND" -> new OutboxItem.RefundDelivery(
                                id, paymentId, rs.getObject("refund_id", UUID.class), attempts);
                        default -> throw new IllegalStateException("unknown outbox kind " + kind);
                    };
                })
                .list();
    }

    // The status guard in these three keeps a finished row from being overwritten by a late writer.

    @Override
    public void markDone(long id, Instant now) {
        jdbc.sql("""
                        UPDATE ledger_outbox SET status = 'DONE', completed_at = :now, last_error = NULL
                         WHERE id = :id AND status = 'PENDING'
                        """)
                .param("now", Timestamps.toDb(now))
                .param("id", id)
                .update();
    }

    @Override
    public void reschedule(long id, Instant nextAttemptAt, String error) {
        jdbc.sql("""
                        UPDATE ledger_outbox SET next_attempt_at = :next, last_error = :error
                         WHERE id = :id AND status = 'PENDING'
                        """)
                .param("next", Timestamps.toDb(nextAttemptAt))
                .param("error", truncate(error))
                .param("id", id)
                .update();
    }

    @Override
    public void markDead(long id, String error) {
        jdbc.sql("""
                        UPDATE ledger_outbox SET status = 'DEAD', last_error = :error
                         WHERE id = :id AND status = 'PENDING'
                        """)
                .param("error", truncate(error))
                .param("id", id)
                .update();
    }

    @Override
    public OutboxStats stats() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM ledger_outbox WHERE status = 'PENDING') AS pending,
                               (SELECT count(*) FROM ledger_outbox WHERE status = 'DEAD') AS dead,
                               (SELECT min(created_at) FROM ledger_outbox WHERE status = 'PENDING') AS oldest
                        """)
                .query((rs, rowNum) -> {
                    OffsetDateTime oldest = rs.getObject("oldest", OffsetDateTime.class);
                    return new OutboxStats(rs.getLong("pending"), rs.getLong("dead"), oldest == null ? null : oldest.toInstant());
                })
                .single();
    }

    @Override
    public boolean requeueCapture(UUID paymentId, Instant now) {
        return jdbc.sql("""
                        UPDATE ledger_outbox
                           SET status = 'PENDING', next_attempt_at = :now, attempts = 0, completed_at = NULL, last_error = NULL
                         WHERE kind = 'CAPTURE' AND payment_id = :id AND status IN ('DONE', 'DEAD')
                        """)
                .param("now", Timestamps.toDb(now)).param("id", paymentId).update() == 1;
    }

    @Override
    public boolean requeueRefund(UUID refundId, Instant now) {
        return jdbc.sql("""
                        UPDATE ledger_outbox
                           SET status = 'PENDING', next_attempt_at = :now, attempts = 0, completed_at = NULL, last_error = NULL
                         WHERE kind = 'REFUND' AND refund_id = :id AND status IN ('DONE', 'DEAD')
                        """)
                .param("now", Timestamps.toDb(now)).param("id", refundId).update() == 1;
    }

    private static String truncate(String text) {
        return text == null || text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }
}