package com.paymesh.verifier.adapter.in.web;

import com.paymesh.verifier.adapter.in.web.ReportModels.ReportResponse;
import com.paymesh.verifier.application.VerificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Both operations are read-only against the ledger, so running a verification on demand needs no
 * special protection. Deliberately absent: anything that touches the checkpoint, because an endpoint
 * that could reset tamper evidence would be the first thing a tamperer called.
 */
@RestController
@RequestMapping("/verification")
class VerificationController {

    private final VerificationService verification;

    VerificationController(VerificationService verification) {
        this.verification = verification;
    }

    @GetMapping
    ResponseEntity<ReportResponse> latest() {
        return verification.latest()
                .map(report -> ResponseEntity.ok(ReportResponse.from(report)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/run")
    ReportResponse run() {
        return ReportResponse.from(verification.runNow());
    }
}