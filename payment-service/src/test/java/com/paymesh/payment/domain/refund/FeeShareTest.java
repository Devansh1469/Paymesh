package com.paymesh.payment.domain.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class FeeShareTest {

    private static Money paise(long value) {
        return Money.ofPaise(value);
    }

    @Test
    void anExactProportionIsReturnedExactly() {
        // 998 of 49,900 is 2%, so a refund of 10,000 returns 200.
        assertThat(FeeShare.of(paise(49_900), paise(998), paise(0), paise(10_000))).isEqualTo(paise(200));
    }

    @Test
    void partsOfOnePaymentReturnTheWholeFeeInTotal() {
        Money gross = paise(49_900);
        Money fee = paise(998);

        Money first = FeeShare.of(gross, fee, paise(0), paise(10_000));
        Money second = FeeShare.of(gross, fee, paise(10_000), paise(10_000));
        Money third = FeeShare.of(gross, fee, paise(20_000), paise(29_900));

        assertThat(first.paise() + second.paise() + third.paise()).isEqualTo(998);
    }

    @Test
    void roundingIsSettledByTheRunningTotalNotRefundByRefund() {
        // A fee of 1 paise on 25: each refund on its own would round to 0 or 1 and could return 0, 1 or 2.
        Money gross = paise(25);
        Money fee = paise(1);

        Money first = FeeShare.of(gross, fee, paise(0), paise(12)); // 0.48 rounds to 0
        Money second = FeeShare.of(gross, fee, paise(12), paise(13)); // the total reaches 1

        assertThat(first).isEqualTo(paise(0));
        assertThat(second).isEqualTo(paise(1));
    }

    @Test
    void aFeeFreePaymentReturnsNoFee() {
        assertThat(FeeShare.of(paise(10_000), paise(0), paise(0), paise(10_000))).isEqualTo(paise(0));
    }

    @Test
    void aPaymentThatIsAllFeeReturnsEachRefundInFull() {
        assertThat(FeeShare.of(paise(100), paise(100), paise(0), paise(40))).isEqualTo(paise(40));
    }

    @Test
    void anyWayOfSplittingAPaymentReturnsExactlyTheFeeAndEveryShareIsWithinItsRefund() {
        Random random = new Random(5);
        for (int trial = 0; trial < 5_000; trial++) {
            long gross = 1 + random.nextInt(100_000);
            long fee = random.nextLong(gross + 1);
            List<Long> parts = split(gross, random);

            long refundedBefore = 0;
            long feeReturned = 0;
            for (long part : parts) {
                long share = FeeShare.of(paise(gross), paise(fee), paise(refundedBefore), paise(part)).paise();

                assertThat(share).isBetween(0L, part); // never more than the refund it travels with
                feeReturned += share;
                refundedBefore += part;
                assertThat(feeReturned).isLessThanOrEqualTo(fee); // never more than was charged, at any point
            }
            assertThat(feeReturned).as("gross %d, fee %d, parts %s", gross, fee, parts).isEqualTo(fee);
        }
    }

    @Test
    void aPartialRefundNeverReturnsMoreThanItsProportion() {
        Random random = new Random(9);
        for (int trial = 0; trial < 2_000; trial++) {
            long gross = 1 + random.nextInt(100_000);
            long fee = random.nextLong(gross + 1);
            long refund = 1 + random.nextLong(gross);

            long share = FeeShare.of(paise(gross), paise(fee), paise(0), paise(refund)).paise();

            // Within one paise of the exact proportion, which is all that rounding allows.
            assertThat(Math.abs(share * gross - fee * refund)).isLessThanOrEqualTo(gross);
        }
    }

    @Test
    void doesNotOverflowOnLargeAmounts() {
        long gross = 9_000_000_000_000_000_000L;

        Money share = FeeShare.of(paise(gross), paise(gross / 50), paise(0), paise(gross / 2));

        assertThat(share.paise()).isEqualTo(gross / 100);
    }

    @Test
    void refusesToReturnMoreThanThePaymentHolds() {
        assertThatThrownBy(() -> FeeShare.of(paise(100), paise(2), paise(60), paise(41)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesAFeeLargerThanThePayment() {
        assertThatThrownBy(() -> FeeShare.of(paise(100), paise(101), paise(0), paise(10)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Cuts {@code total} into between 1 and 8 positive parts at random points. */
    private static List<Long> split(long total, Random random) {
        int pieces = 1 + random.nextInt((int) Math.min(8, total));
        List<Long> cuts = new ArrayList<>();
        while (cuts.size() < pieces - 1) {
            long cut = 1 + random.nextLong(total - 1 <= 0 ? 1 : total - 1);
            if (cut < total && !cuts.contains(cut)) {
                cuts.add(cut);
            }
        }
        cuts.sort(Long::compare);
        List<Long> parts = new ArrayList<>();
        long previous = 0;
        for (long cut : cuts) {
            parts.add(cut - previous);
            previous = cut;
        }
        parts.add(total - previous);
        return parts;
    }
}