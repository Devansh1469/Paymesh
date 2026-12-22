package com.paymesh.payment.domain.ledger;

/** Port to the ledger. Implementations return an outcome and do not throw for expected failures. */
public interface LedgerGateway {

    LedgerOutcome recordCapture(CaptureEntry entry);
}