package com.paymesh.payment.application.rules;

import java.util.UUID;

public class RuleNotFoundException extends RuntimeException {

    public RuleNotFoundException(UUID id) {
        super("routing rule " + id + " not found");
    }
}