package com.paymesh.payment.application.webhook;

import com.paymesh.payment.domain.webhook.ClaimedDelivery;
import com.paymesh.payment.domain.webhook.SecretCipher;
import com.paymesh.payment.domain.webhook.SendOutcome;
import com.paymesh.payment.domain.webhook.WebhookDeliveryRepository;
import com.paymesh.payment.domain.webhook.WebhookEndpoint;
import com.paymesh.payment.domain.webhook.WebhookEndpointRepository;
import com.paymesh.payment.domain.webhook.WebhookRequest;
import com.paymesh.payment.domain.webhook.WebhookSender;
import com.paymesh.payment.domain.webhook.WebhookSigner;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Sends queued webhook events. At-least-once: if this process dies after a merchant accepted an event but before
 * the delivery was recorded, the lease expires and the event is sent again, so merchants deduplicate on the event
 * id. No database transaction is held while a merchant is being called.
 */
@Component
public class WebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);
    /** How long to leave a delivery alone when its endpoint was disabled between being claimed and being sent. */
    private static final Duration DISABLED_RECHECK = Duration.ofSeconds(30);

    private final WebhookDeliveryRepository deliveries;
    private final WebhookEndpointRepository endpoints;
    private final SecretCipher cipher;
    private final WebhookSigner signer;
    private final WebhookSender sender;
    private final WebhookDeliverySettings settings;
    private final WebhookMetrics metrics;
    private final RandomGenerator random;
    private final Clock clock;

    public WebhookDispatcher(
            WebhookDeliveryRepository deliveries,
            WebhookEndpointRepository endpoints,
            SecretCipher cipher,
            WebhookSigner signer,
            WebhookSender sender,
            WebhookDeliverySettings settings,
            WebhookMetrics metrics,
            RandomGenerator random,
            Clock clock) {
        this.deliveries = deliveries;
        this.endpoints = endpoints;
        this.cipher = cipher;
        this.signer = signer;
        this.sender = sender;
        this.settings = settings;
        this.metrics = metrics;
        this.random = random;
        this.clock = clock;
    }

    public int runOnce() {
        return runOnce(clock.instant());
    }

    /** Time is a parameter so tests can move past a backoff or a deadline without sleeping. */
    public int runOnce(Instant now) {
        List<ClaimedDelivery> batch = deliveries.claimDue(now, settings.lease(), settings.batchSize());
        if (batch.isEmpty()) {
            return 0;
        }
        Map<UUID, Semaphore> perEndpoint = new ConcurrentHashMap<>();
        // Virtual threads make waiting on a slow merchant cheap. Closing the executor waits for every attempt.
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (ClaimedDelivery delivery : batch) {
                pool.submit(() -> attempt(delivery, now, perEndpoint));
            }
        }
        return batch.size();
    }

    private void attempt(ClaimedDelivery delivery, Instant now, Map<UUID, Semaphore> perEndpoint) {
        // At most N requests at once to one merchant, so a merchant with many events cannot hog the batch.
        Semaphore gate = perEndpoint.computeIfAbsent(
                delivery.endpointId(), id -> new Semaphore(settings.perEndpointConcurrency()));
        gate.acquireUninterruptibly();
        try {
            process(delivery, now);
        } catch (RuntimeException e) {
            log.error("webhook delivery {} failed unexpectedly; it is retried when its lease expires", delivery.id(), e);
        } finally {
            gate.release();
        }
    }

    private void process(ClaimedDelivery delivery, Instant now) {
        Optional<WebhookEndpoint> found = endpoints.findById(delivery.endpointId());
        if (found.isEmpty() || !found.get().enabled()) {
            deliveries.reschedule(delivery.id(), now.plus(DISABLED_RECHECK), null, "endpoint is disabled");
            return;
        }
        WebhookEndpoint endpoint = found.get();

        List<String> secrets;
        try {
            secrets = endpoint.signingCiphertexts(now).stream()
                    .map(ciphertext -> cipher.decrypt(ciphertext, endpoint.id().toString()))
                    .toList();
        } catch (IllegalStateException e) {
            // Usually a wrong or changed encryption key: an operator problem, not the merchant's. Nothing is sent.
            log.error("cannot decrypt the signing secret of webhook endpoint {}", endpoint.id(), e);
            deliveries.reschedule(
                    delivery.id(), now.plus(settings.backoff().delay(delivery.attempts(), random)), null,
                    "cannot decrypt the signing secret");
            return;
        }

        // The timestamp is that of this attempt, so a late retry still falls inside the merchant's replay window.
        long timestamp = clock.instant().getEpochSecond();
        WebhookRequest request = new WebhookRequest(
                endpoint.url(), delivery.payload(), signer.header(timestamp, delivery.payload(), secrets),
                delivery.eventId(), delivery.type(), delivery.attempts());

        SendOutcome outcome;
        try {
            outcome = sender.send(request);
        } catch (RuntimeException e) {
            outcome = new SendOutcome.Failed(null, "unexpected error: " + e.getClass().getSimpleName());
        }
        switch (outcome) {
            case SendOutcome.Delivered delivered -> {
                deliveries.markDelivered(delivery.id(), now, delivered.statusCode());
                metrics.delivered();
            }
            case SendOutcome.Failed failed -> fail(delivery, now, failed);
        }
    }

    private void fail(ClaimedDelivery delivery, Instant now, SendOutcome.Failed failed) {
        if (!now.isBefore(delivery.createdAt().plus(settings.giveUpAfter()))) {
            // Giving up releases the payment's later events, which were waiting behind this one.
            deliveries.markDead(delivery.id(), failed.statusCode(), failed.reason());
            metrics.deadLettered();
            log.error("webhook delivery {} of event {} gave up after {}: {}",
                    delivery.id(), delivery.eventId(), settings.giveUpAfter(), failed.reason());
            return;
        }
        Duration delay = settings.backoff().delay(delivery.attempts(), random);
        deliveries.reschedule(delivery.id(), now.plus(delay), failed.statusCode(), failed.reason());
        metrics.retrying();
        log.warn("webhook delivery {} of event {} failed (attempt {}), next try in {}: {}",
                delivery.id(), delivery.eventId(), delivery.attempts(), delay, failed.reason());
    }
}