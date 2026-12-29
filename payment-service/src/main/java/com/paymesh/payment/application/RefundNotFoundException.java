package com.paymesh.payment.application;

import java.util.UUID;

public class RefundNotFoundException extends RuntimeException {

    public RefundNotFoundException(UUID id) {
        super("refund " + id + " not found");
    }
}