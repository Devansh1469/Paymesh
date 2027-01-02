package com.paymesh.payment.application.reconciliation;

import com.paymesh.payment.domain.reconciliation.ResolutionAction;

/** What reconciliation reports about itself. Implemented with Micrometer, kept out of the use cases. */
public interface ReconciliationMetrics {

    void runCompleted(boolean ledgerChecked);

    void runFailed();

    void resolved(ResolutionAction action);
}