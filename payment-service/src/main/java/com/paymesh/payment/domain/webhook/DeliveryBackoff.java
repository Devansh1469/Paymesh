package com.paymesh.payment.domain.webhook;

import java.time.Duration;
import java.util.random.RandomGenerator;

/**
 * How long to wait before attempt number {@code attempts + 1}: the base doubled for every attempt so far, capped,
 * then spread by +-20% so that deliveries queued during one outage do not all retry in the same second.
 * The result never exceeds the cap.
 */
public record DeliveryBackoff(Duration base, Duration max) {

    public Duration delay(int attempts, RandomGenerator random) {
        // The exponent is clamped so the shift cannot overflow.
        long factor = 1L << Math.min(Math.max(attempts - 1, 0), 20);
        Duration doubled = base.multipliedBy(factor);
        Duration capped = doubled.compareTo(max) > 0 ? max : doubled;
        Duration jittered = Duration.ofMillis((long) (capped.toMillis() * (0.8 + 0.4 * random.nextDouble())));
        return jittered.compareTo(max) > 0 ? max : jittered;
    }
}