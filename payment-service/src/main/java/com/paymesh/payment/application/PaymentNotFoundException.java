package com.paymesh.payment.application;

import java.util.UUID;

public class PaymentNotFoundException extends RuntimeException {

    public PaymentNotFoundException(UUID id) {
        super("payment " + id + " not found");
    }
}