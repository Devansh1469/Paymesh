package com.paymesh.payment.application.reconciliation;

import java.util.UUID;

public class SettlementNotFoundException extends RuntimeException {

    public SettlementNotFoundException(UUID id) {
        super("settlement file " + id + " not found");
    }
}