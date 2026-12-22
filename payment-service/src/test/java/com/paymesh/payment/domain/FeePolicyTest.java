package com.paymesh.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import org.junit.jupiter.api.Test;

class FeePolicyTest {

    private final FeePolicy twoPercent = new FeePolicy(200);

    @Test
    void takesTheConfiguredShare() {
        assertThat(twoPercent.feeFor(Money.ofRupees(499))).isEqualTo(Money.ofPaise(998));
    }

    @Test
    void roundsHalfUpToTheNearestPaise() {
        assertThat(twoPercent.feeFor(Money.ofPaise(25))).isEqualTo(Money.ofPaise(1)); // 0.50 -> 1
        assertThat(twoPercent.feeFor(Money.ofPaise(24))).isEqualTo(Money.ofPaise(0)); // 0.48 -> 0
    }

    @Test
    void zeroBasisPointsMeansNoFee() {
        assertThat(new FeePolicy(0).feeFor(Money.ofRupees(499))).isEqualTo(Money.ZERO);
    }

    @Test
    void fullBasisPointsTakesEverything() {
        assertThat(new FeePolicy(10_000).feeFor(Money.ofRupees(499))).isEqualTo(Money.ofRupees(499));
    }

    @Test
    void theFeeNeverExceedsTheGrossAmount() {
        for (int bps : new int[] {0, 1, 50, 200, 9_999, 10_000}) {
            for (long paise = 1; paise <= 1_000; paise++) {
                Money gross = Money.ofPaise(paise);
                assertThat(new FeePolicy(bps).feeFor(gross)).isLessThanOrEqualTo(gross);
            }
        }
    }

    @Test
    void rejectsOutOfRangeBasisPoints() {
        assertThatThrownBy(() -> new FeePolicy(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FeePolicy(10_001)).isInstanceOf(IllegalArgumentException.class);
    }
}