package com.paymesh.verifier.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

public record VerificationReport(Instant startedAt, Duration duration, List<CheckResult> results) {

    public VerificationReport {
        results = List.copyOf(results);
    }

    /** The worst finding wins: a violation outranks a check that could not run, which outranks a pass. */
    public Status status() {
        if (results.stream().anyMatch(result -> result.status() == Status.FAIL)) {
            return Status.FAIL;
        }
        if (results.stream().anyMatch(result -> result.status() == Status.ERROR)) {
            return Status.ERROR;
        }
        return Status.PASS;
    }
}