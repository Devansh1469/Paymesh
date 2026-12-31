package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.webhook.ClaimedDelivery;
import com.paymesh.payment.domain.webhook.DeliveryStats;
import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcWebhookDeliveryRepository implements WebhookDeliveryRepository {

    private static final int MAX_ERROR_LENGTH = 255;

    private static final String SUMMARY_COLUMNS = """
            d.id, d.event_id, e.type, d.endpoint_id, d.payment_id, d.status, d.attempts, d.next_attempt_at,
            d.last_status_code, d.last_error, d.created_at, d.delivered_at
            """;

    private final JdbcClient jdbc;

    JdbcWebhookDeliveryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<DeliverySummary> list(String merchantId, DeliveryStatus status, int limit) {
        return jdbc.sql("""
                        SELECT %s
                          FROM webhook_deliveries d
                          JOIN webhook_endpoints ep ON ep.id = d.endpoint_id
                          JOIN webhook_events e ON e.id = d.event_id
                         WHERE ep.merchant_id = :merchantId
                           AND (CAST(:status AS VARCHAR) IS NULL OR d.status = CAST(:status AS VARCHAR))
                         ORDER BY d.id DESC
                         LIMIT :limit
                        """.formatted(SUMMARY_COLUMNS))
                .param("merchantId", merchantId)
                .param("status", status == null ? null : status.name())
                .param("limit", limit)
                .query(JdbcWebhookDeliveryRepository::summary)
                .list();
    }

    @Override
    public Optional<DeliverySummary> find(long id, String merchantId) {
        return jdbc.sql("""
                        SELECT %s
                          FROM webhook_deliveries d
                          JOIN webhook_endpoints ep ON ep.id = d.endpoint_id
                          JOIN webhook_events e ON e.id = d.event_id
                         WHERE d.id = :id AND ep.merchant_id = :merchantId
                        """.formatted(SUMMARY_COLUMNS))
                .param("id", id)
                .param("merchantId", merchantId)
                .query(JdbcWebhookDeliveryRepository::summary)
                .optional();
    }

    /**
     * One statement claims and commits before any merchant is called. SKIP LOCKED lets concurrent workers take
     * different rows, and the lease (next_attempt_at pushed forward) covers a worker that dies mid-send. A leased
     * delivery is still PENDING, so it keeps blocking the payment's later events until it is settled.
     */
    @Override
    public List<ClaimedDelivery> claimDue(Instant now, Duration lease, int limit) {
        return jdbc.sql("""
                        WITH claimed AS (
                            UPDATE webhook_deliveries
                               SET next_attempt_at = :leaseUntil, attempts = attempts + 1
                             WHERE id IN (SELECT c.id
                                            FROM webhook_deliveries c
                                            JOIN webhook_endpoints ep ON ep.id = c.endpoint_id
                                           WHERE c.status = 'PENDING'
                                             AND c.next_attempt_at <= :now
                                             AND ep.enabled
                                             AND NOT EXISTS (SELECT 1 FROM webhook_deliveries earlier
                                                              WHERE earlier.endpoint_id = c.endpoint_id
                                                                AND earlier.payment_id = c.payment_id
                                                                AND earlier.status = 'PENDING'
                                                                AND earlier.id < c.id)
                                           ORDER BY c.id
                                           LIMIT :limit
                                             FOR UPDATE OF c SKIP LOCKED)
                         RETURNING id, event_id, endpoint_id, payment_id, attempts, created_at
                        )
                        SELECT cl.id, cl.event_id, cl.endpoint_id, cl.payment_id, cl.attempts, cl.created_at, e.type, e.payload
                          FROM claimed cl JOIN webhook_events e ON e.id = cl.event_id
                         ORDER BY cl.id
                        """)
                .param("leaseUntil", Timestamps.toDb(now.plus(lease)))
                .param("now", Timestamps.toDb(now))
                .param("limit", limit)
                .query((rs, rowNum) -> new ClaimedDelivery(
                        rs.getLong("id"),
                        rs.getObject("event_id", UUID.class),
                        WebhookEventType.fromWireName(rs.getString("type")).orElseThrow(),
                        rs.getString("payload"),
                        rs.getObject("endpoint_id", UUID.class),
                        rs.getObject("payment_id", UUID.class),
                        rs.getInt("attempts"),
                        Timestamps.fromDb(rs, "created_at")))
                .list();
    }

    // The status guard in these three keeps a settled delivery from being overwritten by a late writer.

    @Override
    public void markDelivered(long id, Instant now, int statusCode) {
        jdbc.sql("""
                        UPDATE webhook_deliveries
                           SET status = 'DELIVERED', delivered_at = :now, last_status_code = :code, last_error = NULL
                         WHERE id = :id AND status = 'PENDING'
                        """)
                .param("now", Timestamps.toDb(now))
                .param("code", statusCode)
                .param("id", id)
                .update();
    }

    @Override
    public void reschedule(long id, Instant nextAttemptAt, Integer statusCode, String error) {
        jdbc.sql("""
                        UPDATE webhook_deliveries
                           SET next_attempt_at = :next, last_status_code = :code, last_error = :error
                         WHERE id = :id AND status = 'PENDING'
                        """)
                .param("next", Timestamps.toDb(nextAttemptAt))
                .param("code", statusCode)
                .param("error", truncate(error))
                .param("id", id)
                .update();
    }

    @Override
    public void markDead(long id, Integer statusCode, String error) {
        jdbc.sql("""
                        UPDATE webhook_deliveries SET status = 'DEAD', last_status_code = :code, last_error = :error
                         WHERE id = :id AND status = 'PENDING'
                        """)
                .param("code", statusCode)
                .param("error", truncate(error))
                .param("id", id)
                .update();
    }

    @Override
    public OptionalLong insertReplay(UUID eventId, UUID endpointId, UUID paymentId, Instant now) {
        return jdbc.sql("""
                        INSERT INTO webhook_deliveries (event_id, endpoint_id, payment_id, next_attempt_at, created_at)
                        VALUES (:eventId, :endpointId, :paymentId, :now, :now)
                        ON CONFLICT DO NOTHING
                        RETURNING id
                        """)
                .param("eventId", eventId)
                .param("endpointId", endpointId)
                .param("paymentId", paymentId)
                .param("now", Timestamps.toDb(now))
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElseGet(OptionalLong::empty);
    }

    @Override
    public DeliveryStats stats() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM webhook_deliveries WHERE status = 'PENDING') AS pending,
                               (SELECT count(*) FROM webhook_deliveries WHERE status = 'DEAD') AS dead,
                               (SELECT min(next_attempt_at) FROM webhook_deliveries WHERE status = 'PENDING') AS earliest
                        """)
                .query((rs, rowNum) -> {
                    OffsetDateTime earliest = rs.getObject("earliest", OffsetDateTime.class);
                    return new DeliveryStats(rs.getLong("pending"), rs.getLong("dead"), earliest == null ? null : earliest.toInstant());
                })
                .single();
    }

    private static DeliverySummary summary(ResultSet rs, int rowNum) throws SQLException {
        OffsetDateTime deliveredAt = rs.getObject("delivered_at", OffsetDateTime.class);
        return new DeliverySummary(
                rs.getLong("id"),
                rs.getObject("event_id", UUID.class),
                WebhookEventType.fromWireName(rs.getString("type")).orElseThrow(),
                rs.getObject("endpoint_id", UUID.class),
                rs.getObject("payment_id", UUID.class),
                DeliveryStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                Timestamps.fromDb(rs, "next_attempt_at"),
                rs.getObject("last_status_code", Integer.class),
                rs.getString("last_error"),
                Timestamps.fromDb(rs, "created_at"),
                deliveredAt == null ? null : deliveredAt.toInstant());
    }

    private static String truncate(String text) {
        return text == null || text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }
}