package com.paymesh.payment.application.reconciliation;

public class ProviderNotFoundException extends RuntimeException {

    public ProviderNotFoundException(String provider) {
        super("provider '" + provider + "' is not configured");
    }
}