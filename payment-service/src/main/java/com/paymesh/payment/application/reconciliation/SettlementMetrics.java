package com.paymesh.payment.application.reconciliation;

/** What settlement import reports about itself. Implemented with Micrometer, kept out of the use case. */
public interface SettlementMetrics {

    void imported();

    /** A file that had already been imported, recognised by its checksum. */
    void duplicate();

    /** A file that could not be trusted, or that was for a provider we do not have. */
    void rejected();
}