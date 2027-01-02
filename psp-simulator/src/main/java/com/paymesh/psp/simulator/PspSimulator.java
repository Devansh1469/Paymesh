package com.paymesh.psp.simulator;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Behaviour of the fake PSPs. All state is in memory; this is a test tool, not a service. */
@Component
public class PspSimulator {

    private static final String DECLINE_REASON = "ISSUER_DECLINED";
    private static final Duration MAX_SETTLEMENT_WINDOW = Duration.ofDays(31);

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

    // What each provider would list in a settlement file: every approved charge and every refund, once,
    // however many times it was asked, and whatever the caller was told.
    private final Map<String, List<ProviderEvent>> events = new ConcurrentHashMap<>();
    private final Map<String, SettlementFaults> settlementFaults = new ConcurrentHashMap<>();

    private final RandomGenerator random;
    private final Sleeper sleeper;
    private final Clock clock;

    public PspSimulator(RandomGenerator random, Sleeper sleeper) {
        this(random, sleeper, Clock.systemUTC());
    }

    @Autowired
    public PspSimulator(RandomGenerator random, Sleeper sleeper, Clock clock) {
        this.random = random;
        this.sleeper = sleeper;
        this.clock = clock;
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
        boolean firstTime = false;
        if (outcome == null) {
            outcome = roll(config);
            if (outcome == Outcome.ERROR) {
                throw new PspUnavailableException(psp + " failed to process the request");
            }
            Outcome raced = settled.putIfAbsent(key, outcome);
            if (raced != null) {
                outcome = raced; // a concurrent request with the same reference settled first
            } else {
                firstTime = true;
            }
        }

        // Derived from the key, so every replay of a reference reports the same PSP reference.
        String pspReference = "sim_" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        if (outcome != Outcome.APPROVED) {
            return ChargeResponse.declined(pspReference, DECLINE_REASON);
        }

        if (approvedCharges.putIfAbsent(pspReference, new ApprovedCharge(psp, request.amountPaise())) == null) {
            record(psp, ProviderEvent.Type.CHARGE, request.reference(), pspReference, request.amountPaise());
        }
        // The charge has happened and is in the provider's records whatever the caller sees. A lost response
        // is the answer that never arrives; asking again with the same reference returns the original answer.
        if (firstTime && config.lostResponsePercent() > 0 && random.nextInt(100) < config.lostResponsePercent()) {
            throw new PspUnavailableException(psp + " lost the response to a charge it processed");
        }
        return ChargeResponse.approved(pspReference);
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
        record(psp, ProviderEvent.Type.REFUND, request.reference(), pspReference, request.amountPaise());
        return RefundResponse.refunded(pspReference);
    }

    /** The provider's settlement file for a half-open window: from inclusive, to exclusive. */
    public String settlement(String psp, Instant from, Instant to) {
        configOf(psp);
        if (!to.isAfter(from)) {
            throw new IllegalArgumentException("'to' must be after 'from'");
        }
        if (Duration.between(from, to).compareTo(MAX_SETTLEMENT_WINDOW) > 0) {
            throw new IllegalArgumentException("the window cannot be longer than 31 days");
        }
        return SettlementWriter.write(
                psp, from, to, clock.instant(), events(psp), settlementFaults.getOrDefault(psp, SettlementFaults.NONE));
    }

    /** What the provider has actually done, for tests and demos to compare a file against. */
    public List<ProviderEvent> events(String psp) {
        configOf(psp);
        return List.copyOf(events.getOrDefault(psp, List.of()));
    }

    public void setSettlementFaults(String psp, SettlementFaults faults) {
        configOf(psp);
        settlementFaults.put(psp, faults);
    }

    public void clearSettlementFaults(String psp) {
        configOf(psp);
        settlementFaults.remove(psp);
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

    private void record(String psp, ProviderEvent.Type type, String merchantReference, String pspReference, long amountPaise) {
        events.computeIfAbsent(psp, name -> new CopyOnWriteArrayList<>())
                .add(new ProviderEvent(type, merchantReference, pspReference, amountPaise, clock.instant()));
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