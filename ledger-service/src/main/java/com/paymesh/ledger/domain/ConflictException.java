package com.paymesh.ledger.domain;

/** The request clashes with existing state, e.g. a reused reference. Mapped to HTTP 409. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}