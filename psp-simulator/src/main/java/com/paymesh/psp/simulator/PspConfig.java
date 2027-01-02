package com.paymesh.psp.simulator;

/**
 * Fault profile of one simulated PSP. Every request rolls once over 0-99: the first
 * {@code errorPercent} values are technical failures, the next {@code declinePercent}
 * are issuer declines, and the rest are approvals.
 *
 * <p>{@code lostResponsePercent} applies on top, to a charge that was approved: the provider has
 * charged the customer, but the answer never reaches the caller, who sees a failure. That is how a
 * timeout hides a successful charge, and what settlement reconciliation exists to find. It is
 * optional in JSON and defaults to 0, so every request written before it existed still works.
 */
public record PspConfig(
        int errorPercent,
        int declinePercent,
        long minLatencyMillis,
        long maxLatencyMillis,
        PspMode mode,
        Integer lostResponsePercent) {

    public PspConfig {
        // An Integer, not an int: Jackson refuses to read a missing field into a primitive.
        lostResponsePercent = lostResponsePercent == null ? 0 : lostResponsePercent;
        if (mode == null) {
            throw new IllegalArgumentException("mode is required");
        }
        if (errorPercent < 0 || declinePercent < 0 || errorPercent + declinePercent > 100) {
            throw new IllegalArgumentException("errorPercent and declinePercent must be >= 0 and sum to at most 100");
        }
        if (minLatencyMillis < 0 || maxLatencyMillis < minLatencyMillis) {
            throw new IllegalArgumentException("latency range must satisfy 0 <= min <= max");
        }
        if (lostResponsePercent < 0 || lostResponsePercent > 100) {
            throw new IllegalArgumentException("lostResponsePercent must be between 0 and 100");
        }
    }

    /** The usual profile: no lost responses. For Java callers. */
    public PspConfig(int errorPercent, int declinePercent, long minLatencyMillis, long maxLatencyMillis, PspMode mode) {
        this(errorPercent, declinePercent, minLatencyMillis, maxLatencyMillis, mode, 0);
    }
}