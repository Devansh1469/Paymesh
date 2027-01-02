package com.paymesh.payment.domain.reconciliation;

public interface ProviderReversalRepository {

    /** @return false, writing nothing, if this break already has its reversal recorded */
    boolean insert(ProviderReversal reversal);
}