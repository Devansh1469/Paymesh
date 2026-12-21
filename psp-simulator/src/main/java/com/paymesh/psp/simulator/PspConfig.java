package com.paymesh.psp.simulator;

/**
 * Fault profile of one simulated PSP. Every request rolls once over 0-99: the first
 * {@code errorPercent} values are technical failures, the next {@code declinePercent}
 * are issuer declines, and the rest are approvals.
 */
public record PspConfig(
        int errorPercent, int declinePercent, long minLatencyMillis, long maxLatencyMillis, PspMode mode) {

    public PspConfig {
        if (mode == null) {
            throw new IllegalArgumentException("mode is required");
        }
        if (errorPercent < 0 || declinePercent < 0 || errorPercent + declinePercent > 100) {
            throw new IllegalArgumentException("errorPercent and declinePercent must be >= 0 and sum to at most 100");
        }
        if (minLatencyMillis < 0 || maxLatencyMillis < minLatencyMillis) {
            throw new IllegalArgumentException("latency range must satisfy 0 <= min <= max");
        }
    }
}