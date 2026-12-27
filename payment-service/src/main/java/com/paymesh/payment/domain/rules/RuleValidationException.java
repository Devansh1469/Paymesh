package com.paymesh.payment.domain.rules;

/** A routing rule is inconsistent. Mapped to HTTP 422 at the API edge. */
public class RuleValidationException extends RuntimeException {

    public RuleValidationException(String message) {
        super(message);
    }
}