package com.paymesh.payment.domain;

import com.paymesh.common.money.Money;

/** Platform fee as basis points of the gross amount (1 bp = 0.01%). */
public record FeePolicy(int basisPoints) {

    private static final long BPS_DENOMINATOR = 10_000;

    public FeePolicy {
        if (basisPoints < 0 || basisPoints > BPS_DENOMINATOR) {
            throw new IllegalArgumentException("basisPoints must be between 0 and " + BPS_DENOMINATOR);
        }
    }

    /**
     * Rounds half up to the nearest paise. The merchant receives gross minus this fee, so the
     * two legs always add up to the gross exactly and the ledger entry always balances.
     */
    public Money feeFor(Money gross) {
        long scaled = Math.addExact(Math.multiplyExact(gross.paise(), (long) basisPoints), BPS_DENOMINATOR / 2);
        return Money.ofPaise(scaled / BPS_DENOMINATOR);
    }
}