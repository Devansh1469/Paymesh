package com.paymesh.payment.application;

import com.paymesh.payment.domain.refund.RefundStatus;

/** What the refund use case reports about itself. Implemented with Micrometer, kept out of the use case. */
public interface RefundMetrics {

    /** @param status SUCCEEDED or FAILED */
    void completed(RefundStatus status);
}