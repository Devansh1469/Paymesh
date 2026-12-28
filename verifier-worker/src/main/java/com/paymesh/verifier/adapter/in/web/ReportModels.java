package com.paymesh.verifier.adapter.in.web;

import com.paymesh.verifier.domain.Check;
import com.paymesh.verifier.domain.CheckResult;
import com.paymesh.verifier.domain.Status;
import com.paymesh.verifier.domain.VerificationReport;
import java.time.Instant;
import java.util.List;

/** Wire format, kept apart from the domain so the API can evolve independently. */
final class ReportModels {

    private ReportModels() {}

    record CheckResponse(
            Check check, String description, Status status, long violations, String detail, List<String> examples) {

        static CheckResponse from(CheckResult result) {
            return new CheckResponse(
                    result.check(), result.check().description(), result.status(), result.violations(),
                    result.detail(), result.examples());
        }
    }

    record ReportResponse(Status status, Instant startedAt, long durationMillis, List<CheckResponse> checks) {

        static ReportResponse from(VerificationReport report) {
            return new ReportResponse(
                    report.status(), report.startedAt(), report.duration().toMillis(),
                    report.results().stream().map(CheckResponse::from).toList());
        }
    }
}