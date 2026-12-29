package com.paymesh.payment.domain.refund;

import com.paymesh.common.money.Money;
import java.math.BigInteger;

/**
 * How much of the platform fee goes back with a refund.
 *
 * <p>The fee returned once {@code refunded} of {@code gross} has been refunded is
 * {@code round-half-up(fee * refunded / gross)}. A refund's share is the difference between that
 * figure after it and before it. The shares therefore telescope: over any series of refunds they add
 * up to the cumulative figure for the total refunded, and when the payment is refunded in full that
 * is exactly the original fee, however it was split. Rounding each refund on its own could not
 * promise that.
 *
 * <p>Each share is between zero and the refund itself, because the fee cannot exceed the gross.
 */
public final class FeeShare {

    private FeeShare() {}

    /** @param refundedBefore what has already been refunded successfully, excluding this refund */
    public static Money of(Money gross, Money fee, Money refundedBefore, Money refund) {
        if (gross.paise() == 0 || fee.compareTo(gross) > 0) {
            throw new IllegalArgumentException("the fee must be between zero and the gross amount");
        }
        long total = Math.addExact(refundedBefore.paise(), refund.paise());
        if (total > gross.paise()) {
            throw new IllegalArgumentException("refunds of " + total + " paise exceed the payment of " + gross.paise());
        }
        long after = cumulative(gross.paise(), fee.paise(), total);
        long before = cumulative(gross.paise(), fee.paise(), refundedBefore.paise());
        return Money.ofPaise(after - before);
    }

    /** Half-up rounding in integers: floor((2 * fee * refunded + gross) / (2 * gross)). BigInteger, so it cannot overflow. */
    static long cumulative(long gross, long fee, long refunded) {
        BigInteger twiceProduct = BigInteger.valueOf(fee).multiply(BigInteger.valueOf(refunded)).shiftLeft(1);
        return twiceProduct.add(BigInteger.valueOf(gross)).divide(BigInteger.valueOf(gross).shiftLeft(1)).longValueExact();
    }
}