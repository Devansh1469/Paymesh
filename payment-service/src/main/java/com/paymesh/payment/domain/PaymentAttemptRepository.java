package com.paymesh.payment.domain;

import java.util.List;
import java.util.UUID;
import java.util.Optional;

public interface PaymentAttemptRepository {

    void insert(PaymentAttempt attempt);

    /** In attempt order. */
    List<PaymentAttempt> findByPaymentId(UUID paymentId);

    /** The attempt in which a provider approved the payment, if there was one. */
    Optional<PaymentAttempt> findApproval(UUID paymentId);
}