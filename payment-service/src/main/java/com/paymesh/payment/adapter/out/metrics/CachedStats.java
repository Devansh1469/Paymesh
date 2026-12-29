package com.paymesh.payment.adapter.out.metrics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A figure read from the database for a gauge, cached for a few seconds so a scrape never turns into a
 * query storm. If it cannot be read, {@link #get()} returns null and the gauge reports NaN (a gap on
 * the graph), never zero: "I could not look" must not read as "nothing is waiting".
 */
final class CachedStats<T> {

    private static final Logger log = LoggerFactory.getLogger(CachedStats.class);

    private record Cached<T>(T value, Instant expiresAt) {}

    private final String what;
    private final Supplier<T> source;
    private final Clock clock;
    private final Duration ttl;
    private volatile Cached<T> cached;

    CachedStats(String what, Supplier<T> source, Clock clock, Duration ttl) {
        this.what = what;
        this.source = source;
        this.clock = clock;
        this.ttl = ttl;
    }

    T get() {
        Cached<T> current = cached;
        Instant now = clock.instant();
        if (current != null && now.isBefore(current.expiresAt())) {
            return current.value();
        }
        try {
            T fresh = source.get();
            cached = new Cached<>(fresh, now.plus(ttl));
            return fresh;
        } catch (RuntimeException e) {
            log.warn("could not read {}: {}", what, e.toString());
            return null;
        }
    }
}