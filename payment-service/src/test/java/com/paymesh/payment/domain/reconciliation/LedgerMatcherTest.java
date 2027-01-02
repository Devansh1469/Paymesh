package com.paymesh.payment.domain.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerMatcherTest {

    private final UUID payment = UUID.randomUUID();
    private final ExpectedLedgerEntry capture = new ExpectedLedgerEntry(
            BreakSubject.CHARGE, "payment:" + payment, payment.toString(), payment, Money.ofPaise(49_900));
    private final ExpectedLedgerEntry refund = new ExpectedLedgerEntry(
            BreakSubject.REFUND, "refund:abc", "abc", null, Money.ofPaise(10_000));

    @Test
    void entriesThatMatchProduceNothing() {
        assertThat(LedgerMatcher.match("alpha", List.of(capture, refund), Map.of("payment:" + payment, 49_900L, "refund:abc", 10_000L))).isEmpty();
    }

    @Test
    void aSuccessWithNoEntryIsMissingInTheLedger() {
        assertThat(LedgerMatcher.match("alpha", List.of(capture), Map.of())).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.MISSING_IN_LEDGER);
            assertThat(b.subject()).isEqualTo(BreakSubject.CHARGE);
            assertThat(b.reference()).isEqualTo(payment.toString());
            assertThat(b.expectedPaise()).isEqualTo(49_900);
            assertThat(b.actualPaise()).isNull();
        });
    }

    @Test
    void anEntryWithAnotherTotalIsAMismatchCarryingBothAmounts() {
        assertThat(LedgerMatcher.match("alpha", List.of(refund), Map.of("refund:abc", 9_000L))).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.LEDGER_AMOUNT_MISMATCH);
            assertThat(b.subject()).isEqualTo(BreakSubject.REFUND);
            assertThat(b.expectedPaise()).isEqualTo(10_000);
            assertThat(b.actualPaise()).isEqualTo(9_000);
        });
    }

    @Test
    void theTypesThatNeedTheLedgerAreTheLedgerFamily() {
        assertThat(BreakType.MISSING_IN_LEDGER.ledgerFamily()).isTrue();
        assertThat(BreakType.LEDGER_AMOUNT_MISMATCH.ledgerFamily()).isTrue();
        assertThat(BreakType.UNCONFIRMED.ledgerFamily()).isFalse();
    }
}