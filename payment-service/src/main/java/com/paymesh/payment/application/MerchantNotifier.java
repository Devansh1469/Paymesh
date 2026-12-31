package com.paymesh.payment.application;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.refund.Refund;

/**
 * Tells merchants what happened to their payments and refunds. Both methods must be called inside the
 * transaction that records the outcome: the notification is then queued together with the outcome, or not
 * at all, and a merchant can neither miss an outcome nor be told about one that was rolled back.
 */
public interface MerchantNotifier {

    /** @throws IllegalArgumentException unless the payment has succeeded or failed */
    void paymentCompleted(Payment payment);

    /** @throws IllegalArgumentException unless the refund has succeeded or failed */
    void refundCompleted(Refund refund);
}