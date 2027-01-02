package com.paymesh.payment.domain.reconciliation;

/** OPEN until an operator resolves it, or a later run no longer finds it (CLEARED). */
public enum BreakStatus {
    OPEN,
    RESOLVED,
    CLEARED
}