package com.paymesh.verifier.application;

import com.paymesh.verifier.domain.VerificationReport;

/** Told about every finished run, for example to publish metrics. */
public interface VerificationListener {

    void onReport(VerificationReport report);
}