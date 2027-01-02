package com.paymesh.payment.domain.reconciliation;

/** What our records say about one charge attempt. UNRECORDED: the payment exists but this attempt's outcome was never saved. */
public enum AttemptState {
    APPROVED,
    DECLINED,
    UNAVAILABLE,
    UNRECORDED
}