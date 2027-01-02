package com.paymesh.payment.application;

import com.paymesh.payment.domain.PaymentStatus;

/** What the payment use case reports about itself. Implemented with Micrometer, kept out of the use case. */
public interface PaymentMetrics {

    /** @param attempts how many provider calls the payment needed (more than one means failover) */
    void completed(PaymentStatus status, int attempts);

    /** A payment that a crash had left PROCESSING was settled by the recovery sweeper. */
    void recovered(PaymentStatus status);
}