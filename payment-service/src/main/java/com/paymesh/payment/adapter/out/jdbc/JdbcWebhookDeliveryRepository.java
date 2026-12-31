package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcWebhookDeliveryRepository implements WebhookDeliveryRepository {

    private final JdbcClient jdbc;

    JdbcWebhookDeliveryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<DeliverySummary> list(String merchantId, DeliveryStatus status, int limit) {
        return jdbc.sql("""
                        SELECT d.id, d.event_id, e.type, d.endpoint_id, d.payment_id, d.status, d.attempts,
                               d.next_attempt_at, d.last_status_code, d.last_error, d.created_at, d.delivered_at
                          FROM webhook_deliveries d
                          JOIN webhook_endpoints ep ON ep.id = d.endpoint_id
                          JOIN webhook_events e ON e.id = d.event_id
                         WHERE ep.merchant_id = :merchantId
                           AND (CAST(:status AS VARCHAR) IS NULL OR d.status = CAST(:status AS VARCHAR))
                         ORDER BY d.id DESC
                         LIMIT :limit
                        """)
                .param("merchantId", merchantId)
                .param("status", status == null ? null : status.name())
                .param("limit", limit)
                .query((rs, rowNum) -> {
                    OffsetDateTime deliveredAt = rs.getObject("delivered_at", OffsetDateTime.class);
                    Instant delivered = deliveredAt == null ? null : deliveredAt.toInstant();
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
                            delivered);
                })
                .list();
    }
}