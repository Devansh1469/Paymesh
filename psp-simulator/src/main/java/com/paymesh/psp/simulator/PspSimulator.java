package com.paymesh.psp.simulator;

import java.nio.charset.StandardCharsets; // Provides standard character encodings such as UTF-8 for converting strings to bytes.
import java.util.Map; // Defines a collection that stores data as key-value pairs.
import java.util.TreeMap; // Stores key-value pairs in sorted order based on their keys.
import java.util.UUID; // Represents universally unique identifiers.
import java.util.concurrent.ConcurrentHashMap; // Provides a thread-safe map for concurrent access by multiple threads.
import java.util.random.RandomGenerator; // Provides an interface for generating random numbers.
import org.springframework.stereotype.Component; // Marks a class as a Spring-managed component for automatic dependency injection.

/** Behaviour of the fake PSPs. All state is in memory; this is a test tool, not a service. */
@Component
public class PspSimulator {

    private static final String DECLINE_REASON = "ISSUER_DECLINED";

    private enum Outcome {
        ERROR,
        DECLINED,
        APPROVED
    }

    private final Map<String, PspConfig> configs = new ConcurrentHashMap<>();

    // Definitive answers per (psp, reference), like a real PSP: a repeated reference returns the
    // original result instead of charging again. Technical errors are not stored, because a
    // retry after an error may succeed. Unbounded by design; the simulator is short-lived.
    private final Map<String, Outcome> settled = new ConcurrentHashMap<>();

    private final RandomGenerator random;
    private final Sleeper sleeper;

    public PspSimulator(RandomGenerator random, Sleeper sleeper) {
        this.random = random;
        this.sleeper = sleeper;
        // Different speeds give the router something to choose between later.
        configs.put("alpha", new PspConfig(0, 2, 50, 150, PspMode.UP));
        configs.put("bravo", new PspConfig(0, 2, 100, 300, PspMode.UP));
        configs.put("charlie", new PspConfig(0, 2, 200, 500, PspMode.UP));
    }

    public ChargeResponse charge(String psp, ChargeRequest request) {
        PspConfig config = configOf(psp);

        // Latency applies even to a DOWN PSP: slow-then-failing is how a hanging provider looks to callers.
        long delay = latency(config);
        if (delay > 0) {
            sleeper.sleep(delay);
        }
        if (config.mode() == PspMode.DOWN) {
            throw new PspUnavailableException(psp + " is down");
        }

        String key = psp + ':' + request.reference();
        Outcome outcome = settled.get(key);
        if (outcome == null) {
            outcome = roll(config);
            if (outcome == Outcome.ERROR) {
                throw new PspUnavailableException(psp + " failed to process the request");
            }
            Outcome raced = settled.putIfAbsent(key, outcome);
            if (raced != null) {
                outcome = raced; // a concurrent request with the same reference settled first
            }
        }

        // Derived from the key, so every replay of a reference reports the same PSP reference.
        String pspReference = "sim_" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        return outcome == Outcome.APPROVED
                ? ChargeResponse.approved(pspReference)
                : ChargeResponse.declined(pspReference, DECLINE_REASON);
    }

    public Map<String, PspConfig> configs() {
        return new TreeMap<>(configs);
    }

    /** Only the known PSPs can be reconfigured, so a typo in the URL fails instead of silently adding one. */
    public PspConfig configure(String psp, PspConfig config) {
        configOf(psp);
        configs.put(psp, config);
        return config;
    }

    private PspConfig configOf(String psp) {
        PspConfig config = configs.get(psp);
        if (config == null) {
            throw new UnknownPspException(psp);
        }
        return config;
    }

    private Outcome roll(PspConfig config) {
        int dice = random.nextInt(100);
        if (dice < config.errorPercent()) {
            return Outcome.ERROR;
        }
        if (dice < config.errorPercent() + config.declinePercent()) {
            return Outcome.DECLINED;
        }
        return Outcome.APPROVED;
    }

    private long latency(PspConfig config) {
        long spread = config.maxLatencyMillis() - config.minLatencyMillis();
        return spread == 0 ? config.minLatencyMillis() : config.minLatencyMillis() + random.nextLong(spread + 1);
    }
}