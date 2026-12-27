package com.paymesh.payment.domain.ledger;

import com.paymesh.common.events.PaymentCaptured;

/**
 * Port to the ledger. The payment side states what happened; how it is booked is the ledger's
 * business. Implementations return an outcome and do not throw for expected failures.
 */
public interface LedgerGateway {

    LedgerOutcome recordCapture(PaymentCaptured event);
}