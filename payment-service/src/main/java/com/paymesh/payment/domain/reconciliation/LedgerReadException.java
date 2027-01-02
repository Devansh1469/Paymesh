package com.paymesh.payment.domain.reconciliation;

public class LedgerReadException extends RuntimeException {

    public LedgerReadException(String message) {
        super(message);
    }
}