package com.paymesh.payment.adapter.in.web;

import com.paymesh.payment.domain.webhook.DeliveryStatus;
import com.paymesh.payment.domain.webhook.DeliverySummary;
import com.paymesh.payment.domain.webhook.WebhookEndpoint;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Wire format for webhooks, kept apart from the domain so the API can evolve independently. */
public final class WebhookApiModels {

    private WebhookApiModels() {}

    public record CreateEndpointRequest(
            @NotBlank @Size(max = 64) String merchantId,
            @NotBlank @Size(max = 2048) String url,
            Set<String> eventTypes) {}

    public record MerchantScope(@NotBlank @Size(max = 64) String merchantId) {}

    public record RotateSecretRequest(@NotBlank @Size(max = 64) String merchantId, Integer overlapMinutes) {}

    /** Never carries a secret. */
    public record EndpointResponse(
            UUID id,
            String merchantId,
            String url,
            List<String> eventTypes,
            boolean enabled,
            boolean rotating,
            Instant createdAt,
            Instant updatedAt) {

        static EndpointResponse from(WebhookEndpoint endpoint, Instant now) {
            List<String> types = endpoint.eventTypes().stream()
                    .sorted(Comparator.comparingInt(Enum::ordinal))
                    .map(WebhookEventType::wireName)
                    .toList();
            boolean rotating = endpoint.previousSecretExpiresAt() != null && now.isBefore(endpoint.previousSecretExpiresAt());
            return new EndpointResponse(
                    endpoint.id(), endpoint.merchantId(), endpoint.url(), types, endpoint.enabled(), rotating,
                    endpoint.createdAt(), endpoint.updatedAt());
        }
    }

    /** The only response that contains a secret, and the merchant sees it once. */
    public record EndpointWithSecretResponse(
            UUID id,
            String merchantId,
            String url,
            List<String> eventTypes,
            boolean enabled,
            Instant createdAt,
            Instant updatedAt,
            String secret) {

        static EndpointWithSecretResponse from(WebhookEndpoint endpoint, String secret) {
            EndpointResponse base = EndpointResponse.from(endpoint, endpoint.updatedAt());
            return new EndpointWithSecretResponse(
                    base.id(), base.merchantId(), base.url(), base.eventTypes(), base.enabled(),
                    base.createdAt(), base.updatedAt(), secret);
        }
    }

    public record DeliveryResponse(
            long id,
            UUID eventId,
            String eventType,
            UUID endpointId,
            UUID paymentId,
            DeliveryStatus status,
            int attempts,
            Instant nextAttemptAt,
            Integer lastStatusCode,
            String lastError,
            Instant createdAt,
            Instant deliveredAt) {

        static DeliveryResponse from(DeliverySummary d) {
            return new DeliveryResponse(
                    d.id(), d.eventId(), d.eventType().wireName(), d.endpointId(), d.paymentId(), d.status(),
                    d.attempts(), d.nextAttemptAt(), d.lastStatusCode(), d.lastError(), d.createdAt(), d.deliveredAt());
        }
    }
}