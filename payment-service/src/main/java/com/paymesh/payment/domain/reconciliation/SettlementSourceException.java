package com.paymesh.payment.domain.reconciliation;

/** The provider's settlement endpoint did not give us a file. Mapped to HTTP 502. */
public class SettlementSourceException extends RuntimeException {

    public SettlementSourceException(String message) {
        super(message);
    }
}