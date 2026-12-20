package com.paymesh.ledger.domain;

/** A business rule of the ledger was violated. Mapped to HTTP 422 at the API edge. */
public class LedgerValidationException extends RuntimeException {

    public LedgerValidationException(String message) {
        super(message);
    }
}