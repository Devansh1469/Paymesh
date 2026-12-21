package com.paymesh.payment.domain;

import java.util.List;
import java.util.UUID;

public interface PaymentAttemptRepository {

    void insert(PaymentAttempt attempt);

    /** In attempt order. */
    List<PaymentAttempt> findByPaymentId(UUID paymentId);
}