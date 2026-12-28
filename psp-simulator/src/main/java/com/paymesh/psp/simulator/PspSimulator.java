package com.paymesh.psp.simulator;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.random.RandomGenerator;
import org.springframework.stereotype.Component;

/** Behaviour of the fake PSPs. All state is in memory; this is a test tool, not a service. */
@Component
public class PspSimulator {

    private static final String DECLINE_REASON = "ISSUER_DECLINED";

    private enum Outcome {
        ERROR,
        DECLINED,
        APPROVED
    }

    private record ApprovedCharge(String psp, long amountPaise) {}

    private final Map<String, PspConfig> configs = new ConcurrentHashMap<>();

    // Definitive answers per (psp, reference), like a real PSP: a repeated reference returns the
    // original result instead of charging again. Technical errors are not stored, because a
    // retry after an error may succeed. Unbounded by design; the simulator is short-lived.
    private final Map<String, Outcome> settled = new ConcurrentHashMap<>();

    // Charges that were approved, by the provider's reference, so a refund can be checked against them.
    private final Map<String, ApprovedCharge> approvedCharges = new ConcurrentHashMap<>();

    // Refunds work the same way as charges, but deciding one reads and changes what has already been
    // refunded, so these two are only touched while holding refundLock.
    private final Object refundLock = new Object();
    private final Map<String, RefundResponse> settledRefunds = new HashMap<>();
    private final Map<String, Long> refundedSoFar = new HashMap<>();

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
        pause(config);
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
        if (outcome == Outcome.APPROVED) {
            approvedCharges.putIfAbsent(pspReference, new ApprovedCharge(psp, request.amountPaise()));
            return ChargeResponse.approved(pspReference);
        }
        return ChargeResponse.declined(pspReference, DECLINE_REASON);
    }

    /**
     * Refunds all or part of an approved charge. A refund that breaks a business rule (no such
     * charge, or more than is left) is a definitive REJECTED answer. A technical failure is an
     * error, which is not remembered, so a retry can succeed. A repeated reference gets the
     * original answer and refunds nothing twice.
     */
    public RefundResponse refund(String psp, RefundRequest request) {
        PspConfig config = configOf(psp);

        pause(config);
        if (config.mode() == PspMode.DOWN) {
            throw new PspUnavailableException(psp + " is down");
        }

        String key = psp + ':' + request.reference();
        String pspReference = "simref_" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        synchronized (refundLock) {
            RefundResponse earlier = settledRefunds.get(key);
            if (earlier != null) {
                return earlier;
            }
            if (random.nextInt(100) < config.errorPercent()) {
                throw new PspUnavailableException(psp + " failed to process the refund");
            }
            RefundResponse response = decide(psp, request, pspReference);
            settledRefunds.put(key, response);
            return response;
        }
    }

    private RefundResponse decide(String psp, RefundRequest request, String pspReference) {
        ApprovedCharge charge = approvedCharges.get(request.chargeReference());
        if (charge == null || !charge.psp().equals(psp)) {
            return RefundResponse.rejected(pspReference, "UNKNOWN_CHARGE");
        }
        long alreadyRefunded = refundedSoFar.getOrDefault(request.chargeReference(), 0L);
        if (request.amountPaise() > charge.amountPaise() - alreadyRefunded) {
            return RefundResponse.rejected(pspReference, "EXCEEDS_CHARGE");
        }
        refundedSoFar.put(request.chargeReference(), alreadyRefunded + request.amountPaise());
        return RefundResponse.refunded(pspReference);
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

    private void pause(PspConfig config) {
        long delay = latency(config);
        if (delay > 0) {
            sleeper.sleep(delay);
        }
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