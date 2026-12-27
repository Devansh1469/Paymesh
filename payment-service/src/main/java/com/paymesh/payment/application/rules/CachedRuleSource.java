package com.paymesh.payment.application.rules;

import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RoutingRuleRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Serves rules from memory and refreshes them from the database at most once per interval,
 * so a payment never waits on a query. If a refresh fails, the last good rules keep being used:
 * a database blip must not change how payments are routed.
 *
 * <p>Other instances see a rule change after at most one refresh interval. The instance that
 * handled the change calls {@link #invalidate()} and sees it immediately.
 */
public final class CachedRuleSource implements RuleSource {

    private record Snapshot(List<Rule> rules, Instant refreshAfter) {}

    private static final Logger log = LoggerFactory.getLogger(CachedRuleSource.class);

    private final RoutingRuleRepository repository;
    private final Clock clock;
    private final Duration refreshInterval;
    private final ReentrantLock refreshLock = new ReentrantLock();
    // Bumped by every invalidation, so a reload that was already running cannot overwrite newer state.
    private final AtomicLong generation = new AtomicLong();
    private volatile Snapshot snapshot;

    public CachedRuleSource(RoutingRuleRepository repository, Clock clock, Duration refreshInterval) {
        this.repository = repository;
        this.clock = clock;
        this.refreshInterval = refreshInterval;
    }

    @Override
    public List<Rule> activeRules() {
        Snapshot current = snapshot;
        if (current != null && clock.instant().isBefore(current.refreshAfter())) {
            return current.rules();
        }
        if (current == null) {
            refreshLock.lock(); // nothing to serve yet, so wait for the first load
        } else if (!refreshLock.tryLock()) {
            return current.rules(); // someone else is refreshing; serve the last good rules meanwhile
        }
        try {
            Snapshot latest = snapshot; // re-check: another thread may have just refreshed
            if (latest != null && clock.instant().isBefore(latest.refreshAfter())) {
                return latest.rules();
            }
            return reload(latest);
        } finally {
            refreshLock.unlock();
        }
    }

    /** Forces the next call to read the database. */
    public void invalidate() {
        generation.incrementAndGet();
        snapshot = null;
    }

    private List<Rule> reload(Snapshot previous) {
        long startedAt = generation.get();
        Instant now = clock.instant();
        List<Rule> rules;
        try {
            rules = List.copyOf(repository.findActive());
        } catch (RuntimeException e) {
            log.warn("could not refresh routing rules, keeping the previous ones: {}", e.toString());
            List<Rule> keep = previous == null ? List.of() : previous.rules();
            store(startedAt, keep, now); // retried after the normal interval, not on every payment
            return keep;
        }
        store(startedAt, rules, now);
        return rules;
    }

    private void store(long startedAt, List<Rule> rules, Instant now) {
        // A change that landed during the load means these rules may already be out of date.
        // They are used for this call, but not kept, so the next call reads again.
        if (generation.get() == startedAt) {
            snapshot = new Snapshot(rules, now.plus(refreshInterval));
        }
    }
}