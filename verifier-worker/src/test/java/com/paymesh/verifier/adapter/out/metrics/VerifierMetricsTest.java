package com.paymesh.verifier.adapter.out.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.verifier.domain.Check;
import com.paymesh.verifier.domain.CheckResult;
import com.paymesh.verifier.domain.VerificationReport;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class VerifierMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final VerifierMetrics metrics = new VerifierMetrics(registry);

    private static VerificationReport report(CheckResult... overrides) {
        List<CheckResult> results = new ArrayList<>();
        for (Check check : Check.values()) {
            results.add(CheckResult.pass(check, "ok"));
        }
        for (CheckResult override : overrides) {
            results.replaceAll(r -> r.check() == override.check() ? override : r);
        }
        return new VerificationReport(Instant.parse("2026-01-01T10:00:00Z"), Duration.ofMillis(37), results);
    }

    private double status() {
        return registry.get("paymesh.verifier.status").gauge().value();
    }

    private double violations(Check check) {
        return registry.get("paymesh.verifier.violations").tag("check", check.name()).gauge().value();
    }

    @Test
    void theStatusIsUnknownBeforeTheFirstRun() {
        assertThat(status()).isEqualTo(-1);
    }

    @Test
    void aPassingRunReportsOne() {
        metrics.onReport(report());

        assertThat(status()).isEqualTo(1);
        assertThat(violations(Check.ENTRY_BALANCE)).isZero();
    }

    @Test
    void aViolationReportsZeroAndTheCountPerCheck() {
        metrics.onReport(report(CheckResult.fail(Check.ENTRY_BALANCE, 3, "3 entries do not balance", List.of())));

        assertThat(status()).isZero();
        assertThat(violations(Check.ENTRY_BALANCE)).isEqualTo(3);
        assertThat(violations(Check.GLOBAL_BALANCE)).isZero();
    }

    @Test
    void aCheckThatCouldNotRunReportsUnknown() {
        metrics.onReport(report(CheckResult.error(Check.ORPHAN_POSTINGS, "database unreachable")));

        assertThat(status()).isEqualTo(-1);
    }

    @Test
    void recoveryBringsTheStatusBackToOne() {
        metrics.onReport(report(CheckResult.fail(Check.HISTORY_INTACT, 1, "changed", List.of())));
        metrics.onReport(report());

        assertThat(status()).isEqualTo(1);
        assertThat(violations(Check.HISTORY_INTACT)).isZero();
    }

    @Test
    void runsAreCountedByResultAndTimingIsPublished() {
        metrics.onReport(report());
        metrics.onReport(report());
        metrics.onReport(report(CheckResult.fail(Check.GLOBAL_BALANCE, 1, "off", List.of())));

        assertThat(registry.get("paymesh.verifier.runs").tag("result", "pass").counter().count()).isEqualTo(2);
        assertThat(registry.get("paymesh.verifier.runs").tag("result", "fail").counter().count()).isEqualTo(1);
        assertThat(registry.get("paymesh.verifier.last.run.duration.millis").gauge().value()).isEqualTo(37);
        assertThat(registry.get("paymesh.verifier.last.run.timestamp.seconds").gauge().value())
                .isEqualTo(Instant.parse("2026-01-01T10:00:00Z").getEpochSecond());
    }
}