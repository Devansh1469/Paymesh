package com.paymesh.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class AccountTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void creditNormalAccountGrowsWithCredits() {
        Account merchant = Account.open("m-1", AccountType.MERCHANT, CLOCK);

        assertThat(merchant.balance(Money.ofRupees(10), Money.ofRupees(50))).isEqualTo(4_000L);
    }

    @Test
    void debitNormalAccountGrowsWithDebits() {
        Account clearing = Account.open("razorpay", AccountType.PSP_CLEARING, CLOCK);

        assertThat(clearing.balance(Money.ofRupees(50), Money.ofRupees(10))).isEqualTo(4_000L);
    }

    @Test
    void balanceCanBeNegative() {
        Account merchant = Account.open("m-1", AccountType.MERCHANT, CLOCK);

        assertThat(merchant.balance(Money.ofRupees(50), Money.ofRupees(10))).isEqualTo(-4_000L);
    }
}