package com.paymesh.payment.application.reconciliation;

import java.util.UUID;

public class ReconciliationNotFoundException extends RuntimeException {

    public ReconciliationNotFoundException(String what, UUID id) {
        super(what + " " + id + " not found");
    }
}