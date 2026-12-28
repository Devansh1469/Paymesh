package com.paymesh.payment.application.routing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Stops callers from hammering a dependency that has just failed. After a failure everyone
 * skips it for the cooldown. When the cooldown ends, exactly one caller is let through as a
 * probe; its success reopens the gate, its failure starts another cooldown.
 *
 * <p>Used for Redis, where "down" often means "slow to time out", which would otherwise add
 * the timeout to every payment for as long as the outage lasts.
 */
public final class CooldownGate {

    /** The gate is fully open: the last call succeeded, or nothing has failed yet. */
    private static final Instant HEALTHY = Instant.MIN;

    private final Clock clock;
    private final Duration cooldown;
    private final AtomicReference<Instant> retryAt = new AtomicReference<>(HEALTHY);

    public CooldownGate(Clock clock, Duration cooldown) {
        this.clock = clock;
        this.cooldown = cooldown;
    }

    /** True if the caller may use the dependency. A true after a failure means "you are the probe". */
    public boolean allowed() {
        Instant current = retryAt.get();
        if (current.equals(HEALTHY)) {
            return true;
        }
        Instant now = clock.instant();
        if (now.isBefore(current)) {
            return false;
        }
        // Cooldown is over. Only the thread that wins this swap probes; if it never reports
        // back, the gate simply offers another probe after another cooldown.
        return retryAt.compareAndSet(current, now.plus(cooldown));
    }

    public void recordSuccess() {
        retryAt.set(HEALTHY);
    }

    public void recordFailure() {
        retryAt.set(clock.instant().plus(cooldown));
    }

    /** True while the dependency is being skipped. Unlike {@link #allowed()}, reading it changes nothing. */
    public boolean isCoolingDown() {
        Instant current = retryAt.get();
        return !current.equals(HEALTHY) && clock.instant().isBefore(current);
    }
}