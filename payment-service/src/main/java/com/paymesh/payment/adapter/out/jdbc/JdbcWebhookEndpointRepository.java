package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.webhook.WebhookEndpoint;
import com.paymesh.payment.domain.webhook.WebhookEndpointRepository;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcWebhookEndpointRepository implements WebhookEndpointRepository {

    private static final String COLUMNS = """
            id, merchant_id, url, event_types, enabled, secret_ciphertext, previous_secret_ciphertext,
            previous_secret_expires_at, created_at, updated_at
            """;

    private final JdbcClient jdbc;

    JdbcWebhookEndpointRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insert(WebhookEndpoint e) {
        return jdbc.sql("""
                        INSERT INTO webhook_endpoints (id, merchant_id, url, event_types, enabled, secret_ciphertext,
                                                       previous_secret_ciphertext, previous_secret_expires_at,
                                                       created_at, updated_at)
                        VALUES (:id, :merchantId, :url, :eventTypes, :enabled, :secret, :previousSecret, :previousExpires,
                                :createdAt, :updatedAt)
                        ON CONFLICT (merchant_id, url) DO NOTHING
                        """)
                .param("id", e.id())
                .param("merchantId", e.merchantId())
                .param("url", e.url())
                .param("eventTypes", join(e.eventTypes()))
                .param("enabled", e.enabled())
                .param("secret", e.secretCiphertext())
                .param("previousSecret", e.previousSecretCiphertext())
                .param("previousExpires", e.previousSecretExpiresAt() == null ? null : Timestamps.toDb(e.previousSecretExpiresAt()))
                .param("createdAt", Timestamps.toDb(e.createdAt()))
                .param("updatedAt", Timestamps.toDb(e.updatedAt()))
                .update() == 1;
    }

    @Override
    public Optional<WebhookEndpoint> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM webhook_endpoints WHERE id = :id")
                .param("id", id)
                .query(JdbcWebhookEndpointRepository::map)
                .optional();
    }

    @Override
    public List<WebhookEndpoint> findByMerchant(String merchantId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM webhook_endpoints WHERE merchant_id = :merchantId ORDER BY created_at, id")
                .param("merchantId", merchantId)
                .query(JdbcWebhookEndpointRepository::map)
                .list();
    }

    @Override
    public List<WebhookEndpoint> findEnabledByMerchant(String merchantId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM webhook_endpoints WHERE merchant_id = :merchantId AND enabled ORDER BY created_at, id")
                .param("merchantId", merchantId)
                .query(JdbcWebhookEndpointRepository::map)
                .list();
    }

    @Override
    public long countByMerchant(String merchantId) {
        return jdbc.sql("SELECT count(*) FROM webhook_endpoints WHERE merchant_id = :merchantId")
                .param("merchantId", merchantId)
                .query(Long.class)
                .single();
    }

    @Override
    public void update(WebhookEndpoint e) {
        jdbc.sql("""
                        UPDATE webhook_endpoints
                           SET enabled = :enabled, secret_ciphertext = :secret,
                               previous_secret_ciphertext = :previousSecret, previous_secret_expires_at = :previousExpires,
                               updated_at = :updatedAt
                         WHERE id = :id
                        """)
                .param("enabled", e.enabled())
                .param("secret", e.secretCiphertext())
                .param("previousSecret", e.previousSecretCiphertext())
                .param("previousExpires", e.previousSecretExpiresAt() == null ? null : Timestamps.toDb(e.previousSecretExpiresAt()))
                .param("updatedAt", Timestamps.toDb(e.updatedAt()))
                .param("id", e.id())
                .update();
    }

    /** In the order the events are declared, so the stored text does not depend on set iteration order. */
    private static String join(Set<WebhookEventType> types) {
        return types.stream()
                .sorted(Comparator.comparingInt(Enum::ordinal))
                .map(WebhookEventType::wireName)
                .collect(Collectors.joining(","));
    }

    private static Set<WebhookEventType> split(String text) {
        Set<WebhookEventType> types = EnumSet.noneOf(WebhookEventType.class);
        Arrays.stream(text.split(","))
                .filter(name -> !name.isBlank())
                .forEach(name -> types.add(WebhookEventType.fromWireName(name)
                        .orElseThrow(() -> new IllegalStateException("stored webhook endpoint has unknown event type " + name))));
        return types;
    }

    private static WebhookEndpoint map(ResultSet rs, int rowNum) throws SQLException {
        // Goes through the constructor, so a corrupt row fails loudly instead of loading.
        java.time.OffsetDateTime previousExpires = rs.getObject("previous_secret_expires_at", java.time.OffsetDateTime.class);
        Instant previousExpiresAt = previousExpires == null ? null : previousExpires.toInstant();
        return new WebhookEndpoint(
                rs.getObject("id", UUID.class),
                rs.getString("merchant_id"),
                rs.getString("url"),
                split(rs.getString("event_types")),
                rs.getBoolean("enabled"),
                rs.getString("secret_ciphertext"),
                rs.getString("previous_secret_ciphertext"),
                previousExpiresAt,
                Timestamps.fromDb(rs, "created_at"),
                Timestamps.fromDb(rs, "updated_at"));
    }
}