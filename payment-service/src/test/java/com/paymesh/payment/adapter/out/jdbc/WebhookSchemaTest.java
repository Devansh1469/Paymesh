package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.PostgresTestSupport;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

class WebhookSchemaTest extends PostgresTestSupport {

    @Autowired
    private JdbcClient jdbc;

    private UUID payment() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO payments (id, merchant_id, amount_paise, method, status, provider, created_at, updated_at)
                        VALUES (:id, 'm-1', 100, 'UPI', 'SUCCEEDED', 'alpha', :at, :at)
                        """)
                .param("id", id).param("at", OffsetDateTime.now()).update();
        return id;
    }

    private UUID endpoint(String merchant, String url) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO webhook_endpoints (id, merchant_id, url, secret_ciphertext, created_at, updated_at)
                        VALUES (:id, :merchant, :url, 'cipher', :at, :at)
                        """)
                .param("id", id).param("merchant", merchant).param("url", url).param("at", OffsetDateTime.now()).update();
        return id;
    }

    private UUID event(UUID paymentId, String type) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO webhook_events (id, merchant_id, payment_id, type, payload, created_at)
                        VALUES (:id, 'm-1', :paymentId, :type, '{}', :at)
                        """)
                .param("id", id).param("paymentId", paymentId).param("type", type).param("at", OffsetDateTime.now()).update();
        return id;
    }

    private void delivery(UUID eventId, UUID endpointId, UUID paymentId, String status, boolean delivered) {
        jdbc.sql("""
                        INSERT INTO webhook_deliveries (event_id, endpoint_id, payment_id, status, next_attempt_at, created_at, delivered_at)
                        VALUES (:eventId, :endpointId, :paymentId, :status, :at, :at, :deliveredAt)
                        """)
                .param("eventId", eventId).param("endpointId", endpointId).param("paymentId", paymentId)
                .param("status", status).param("at", OffsetDateTime.now())
                .param("deliveredAt", delivered ? OffsetDateTime.now() : null)
                .update();
    }

    @Test
    void anEventMustBeOneOfTheKnownTypes() {
        UUID payment = payment();

        assertThatThrownBy(() -> event(payment, "payment.exploded")).hasStackTraceContaining("webhook_events_type_valid");
    }

    @Test
    void aMerchantHasOneEndpointPerUrl() {
        String merchant = "m-" + UUID.randomUUID();
        endpoint(merchant, "https://example.com/hook");

        assertThatThrownBy(() -> endpoint(merchant, "https://example.com/hook")).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aPreviousSecretWithoutAnExpiryIsRejected() {
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO webhook_endpoints (id, merchant_id, url, secret_ciphertext, previous_secret_ciphertext,
                                                       created_at, updated_at)
                        VALUES (:id, 'm', 'https://example.com/x', 'c', 'old', :at, :at)
                        """)
                        .param("id", UUID.randomUUID()).param("at", OffsetDateTime.now()).update())
                .hasStackTraceContaining("webhook_endpoints_previous_pair");
    }

    @Test
    void aDeliveryIsDeliveredExactlyWhenItHasADeliveryTime() {
        UUID payment = payment();
        UUID event = event(payment, "payment.succeeded");
        UUID endpoint = endpoint("m-" + UUID.randomUUID(), "https://example.com/d");

        assertThatThrownBy(() -> delivery(event, endpoint, payment, "DELIVERED", false))
                .hasStackTraceContaining("webhook_deliveries_delivered_iff");
        assertThatThrownBy(() -> delivery(event, endpoint, payment, "PENDING", true))
                .hasStackTraceContaining("webhook_deliveries_delivered_iff");
    }

    @Test
    void aDeliveryStatusMustBeKnown() {
        UUID payment = payment();
        UUID event = event(payment, "payment.succeeded");
        UUID endpoint = endpoint("m-" + UUID.randomUUID(), "https://example.com/s");

        assertThatThrownBy(() -> delivery(event, endpoint, payment, "SENT", false))
                .hasStackTraceContaining("webhook_deliveries_status_valid");
    }

    @Test
    void anEventWaitsForOnlyOnePendingDeliveryToAnEndpointButFinishedOnesDoNotCount() {
        UUID payment = payment();
        UUID event = event(payment, "payment.succeeded");
        UUID endpoint = endpoint("m-" + UUID.randomUUID(), "https://example.com/p");
        delivery(event, endpoint, payment, "DELIVERED", true);
        delivery(event, endpoint, payment, "PENDING", false); // a replay of a delivered event is fine

        assertThatThrownBy(() -> delivery(event, endpoint, payment, "PENDING", false)).isInstanceOf(DuplicateKeyException.class);
    }
}