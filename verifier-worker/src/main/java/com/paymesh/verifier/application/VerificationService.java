package com.paymesh.verifier.application;

import com.paymesh.verifier.domain.CheckResult;
import com.paymesh.verifier.domain.Status;
import com.paymesh.verifier.domain.VerificationReport;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class VerificationService {

    private static final Logger log = LoggerFactory.getLogger(VerificationService.class);

    private final InvariantVerifier verifier;
    private final List<VerificationListener> listeners;
    private volatile VerificationReport latest;

    public VerificationService(InvariantVerifier verifier, List<VerificationListener> listeners) {
        this.verifier = verifier;
        this.listeners = List.copyOf(listeners);
    }

    /** Synchronized so the scheduled run and a manual run never overlap. */
    public synchronized VerificationReport runNow() {
        Status before = latest == null ? null : latest.status();
        VerificationReport report = verifier.run();
        latest = report;
        logTransition(before, report);
        for (VerificationListener listener : listeners) {
            try {
                listener.onReport(report);
            } catch (RuntimeException e) {
                log.error("a verification listener failed", e);
            }
        }
        return report;
    }

    public Optional<VerificationReport> latest() {
        return Optional.ofNullable(latest);
    }

    /** Logs when the status changes, not on every run, so a standing failure does not flood the log. */
    private void logTransition(Status before, VerificationReport report) {
        Status now = report.status();
        if (now == before) {
            return;
        }
        String problems = report.results().stream()
                .filter(result -> result.status() != Status.PASS)
                .map(this::describe)
                .collect(Collectors.joining("; "));
        switch (now) {
            case PASS -> log.info("ledger verification: all {} checks pass", report.results().size());
            case FAIL -> log.error("LEDGER VERIFICATION FAILED: {}", problems);
            case ERROR -> log.warn("ledger verification incomplete: {}", problems);
        }
    }

    private String describe(CheckResult result) {
        return result.check() + " " + result.status() + " (" + result.detail() + ")";
    }
}