package com.paymesh.payment.domain.webhook;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Where a merchant wants events sent. Immutable: a change returns a new instance. The secrets are held
 * only as ciphertext; decrypting them is the application's job, because it needs the key.
 */
public record WebhookEndpoint(
        UUID id,
        String merchantId,
        String url,
        Set<WebhookEventType> eventTypes,
        boolean enabled,
        String secretCiphertext,
        String previousSecretCiphertext,
        Instant previousSecretExpiresAt,
        Instant createdAt,
        Instant updatedAt) {

    private static final int MAX_MERCHANT_ID_LENGTH = 64;
    private static final int MAX_URL_LENGTH = 2048;

    public WebhookEndpoint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(eventTypes, "eventTypes");
        Objects.requireNonNull(secretCiphertext, "secretCiphertext");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (merchantId == null || merchantId.isBlank() || merchantId.length() > MAX_MERCHANT_ID_LENGTH) {
            throw new WebhookValidationException("merchantId must be 1-" + MAX_MERCHANT_ID_LENGTH + " characters");
        }
        if (url == null || url.isBlank() || url.length() > MAX_URL_LENGTH) {
            throw new WebhookValidationException("url must be 1-" + MAX_URL_LENGTH + " characters");
        }
        if ((previousSecretCiphertext == null) != (previousSecretExpiresAt == null)) {
            throw new WebhookValidationException("a previous secret and its expiry go together");
        }
        eventTypes = Set.copyOf(eventTypes);
    }

    public static WebhookEndpoint create(
            UUID id, String merchantId, String url, Set<WebhookEventType> eventTypes, String secretCiphertext, Clock clock) {
        Instant now = clock.instant();
        return new WebhookEndpoint(id, merchantId, url, eventTypes, true, secretCiphertext, null, null, now, now);
    }

    /** An endpoint that names no event types receives all of them. */
    public boolean subscribesTo(WebhookEventType type) {
        return eventTypes.isEmpty() || eventTypes.contains(type);
    }

    /**
     * Starts using a new secret. The one in use becomes the previous secret and keeps signing for the overlap,
     * so a merchant can switch over without downtime. A second rotation replaces the previous secret.
     */
    public WebhookEndpoint rotated(String newSecretCiphertext, Duration overlap, Clock clock) {
        Instant now = clock.instant();
        return new WebhookEndpoint(
                id, merchantId, url, eventTypes, enabled, newSecretCiphertext, secretCiphertext, now.plus(overlap),
                createdAt, now);
    }

    public WebhookEndpoint withEnabled(boolean enabled, Clock clock) {
        return new WebhookEndpoint(
                id, merchantId, url, eventTypes, enabled, secretCiphertext, previousSecretCiphertext,
                previousSecretExpiresAt, createdAt, clock.instant());
    }

    /** The secrets a delivery is signed with right now: the current one, and the previous one until it expires. */
    public List<String> signingCiphertexts(Instant now) {
        List<String> secrets = new ArrayList<>(2);
        secrets.add(secretCiphertext);
        if (previousSecretCiphertext != null && now.isBefore(previousSecretExpiresAt)) {
            secrets.add(previousSecretCiphertext);
        }
        return secrets;
    }
}