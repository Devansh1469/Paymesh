package com.paymesh.payment.domain.ledger;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentRefunded;

/**
 * Port to the ledger. The payment side states what happened; how it is booked is the ledger's
 * business. Implementations return an outcome and do not throw for expected failures.
 */
public interface LedgerGateway {

    LedgerOutcome recordCapture(PaymentCaptured event);

    LedgerOutcome recordRefund(PaymentRefunded event);
}