package com.paymesh.payment.application.webhook;

import com.paymesh.payment.domain.webhook.SecretCipher;
import com.paymesh.payment.domain.webhook.WebhookEndpoint;
import com.paymesh.payment.domain.webhook.WebhookEndpointRepository;
import com.paymesh.payment.domain.webhook.WebhookEventType;
import com.paymesh.payment.domain.webhook.WebhookUrlPolicy;
import com.paymesh.payment.domain.webhook.WebhookValidationException;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class WebhookEndpointService {

    private static final Duration MIN_OVERLAP = Duration.ofMinutes(1);
    private static final Duration MAX_OVERLAP = Duration.ofDays(7);

    private final WebhookEndpointRepository endpoints;
    private final WebhookUrlPolicy urlPolicy;
    private final SecretCipher cipher;
    private final SecretGenerator secrets;
    private final WebhookSettings settings;
    private final Clock clock;

    public WebhookEndpointService(
            WebhookEndpointRepository endpoints,
            WebhookUrlPolicy urlPolicy,
            SecretCipher cipher,
            SecretGenerator secrets,
            WebhookSettings settings,
            Clock clock) {
        this.endpoints = endpoints;
        this.urlPolicy = urlPolicy;
        this.cipher = cipher;
        this.secrets = secrets;
        this.settings = settings;
        this.clock = clock;
    }

    public CreatedEndpoint create(CreateEndpointCommand command) {
        Set<WebhookEventType> eventTypes = parse(command.eventTypes());
        urlPolicy.validate(command.url());
        // A soft limit: two simultaneous requests could both pass it. It exists to stop runaway fan-out, not to be exact.
        if (command.merchantId() != null
                && endpoints.countByMerchant(command.merchantId()) >= settings.maxEndpointsPerMerchant()) {
            throw new WebhookValidationException(
                    "a merchant can have at most %d webhook endpoints".formatted(settings.maxEndpointsPerMerchant()));
        }

        UUID id = UUID.randomUUID();
        String secret = secrets.generate();
        // The id is the associated data, so this ciphertext only decrypts on this endpoint's own row.
        WebhookEndpoint endpoint = WebhookEndpoint.create(
                id, command.merchantId(), command.url(), eventTypes, cipher.encrypt(secret, id.toString()), clock);
        if (!endpoints.insert(endpoint)) {
            throw new WebhookConflictException("this merchant already has an endpoint for " + command.url());
        }
        return new CreatedEndpoint(endpoint, secret);
    }

    public List<WebhookEndpoint> list(String merchantId) {
        return endpoints.findByMerchant(merchantId);
    }

    /**
     * Issues a new secret. The old one keeps signing alongside it for {@code overlap} (the default if null),
     * so the merchant can deploy the new one before the old one stops being sent.
     */
    public CreatedEndpoint rotateSecret(UUID id, String merchantId, Duration overlap) {
        WebhookEndpoint endpoint = owned(id, merchantId);
        Duration effective = overlap == null ? settings.defaultSecretOverlap() : overlap;
        if (effective.compareTo(MIN_OVERLAP) < 0 || effective.compareTo(MAX_OVERLAP) > 0) {
            throw new WebhookValidationException("the overlap must be between 1 minute and 7 days");
        }
        String secret = secrets.generate();
        WebhookEndpoint rotated = endpoint.rotated(cipher.encrypt(secret, id.toString()), effective, clock);
        endpoints.update(rotated);
        return new CreatedEndpoint(rotated, secret);
    }

    /** A disabled endpoint receives nothing new. Deliveries already queued for it wait until it is enabled again. */
    public WebhookEndpoint setEnabled(UUID id, String merchantId, boolean enabled) {
        WebhookEndpoint updated = owned(id, merchantId).withEnabled(enabled, clock);
        endpoints.update(updated);
        return updated;
    }

    private WebhookEndpoint owned(UUID id, String merchantId) {
        return endpoints.findById(id)
                .filter(endpoint -> endpoint.merchantId().equals(merchantId))
                .orElseThrow(() -> new WebhookNotFoundException(id));
    }

    private static Set<WebhookEventType> parse(Set<String> names) {
        Set<WebhookEventType> types = EnumSet.noneOf(WebhookEventType.class);
        if (names == null) {
            return types;
        }
        for (String name : names) {
            types.add(WebhookEventType.fromWireName(name).orElseThrow(() -> new WebhookValidationException(
                    "unknown event type '%s'; known types: %s".formatted(name, WebhookEventType.wireNames()))));
        }
        return types;
    }
}