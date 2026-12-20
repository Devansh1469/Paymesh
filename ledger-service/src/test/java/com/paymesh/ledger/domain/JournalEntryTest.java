package com.paymesh.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JournalEntryTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    private final UUID pspClearing = UUID.randomUUID();
    private final UUID merchant = UUID.randomUUID();
    private final UUID platformFee = UUID.randomUUID();

    // Rs 499 collected via a PSP: Rs 497 owed to the merchant, Rs 2 platform fee.
    private List<Posting> capture() {
        return List.of(
                Posting.debit(pspClearing, Money.ofRupees(499)),
                Posting.credit(merchant, Money.ofPaise(49_700)),
                Posting.credit(platformFee, Money.ofRupees(2)));
    }

    @Test
    void createsBalancedEntry() {
        JournalEntry entry = JournalEntry.create("payment:p1:capture", "Card capture", capture(), CLOCK);

        assertThat(entry.postings()).hasSize(3);
        assertThat(entry.createdAt()).isEqualTo(CLOCK.instant());
    }

    @Test
    void rejectsUnbalancedEntry() {
        List<Posting> postings = List.of(
                Posting.debit(pspClearing, Money.ofRupees(499)),
                Posting.credit(merchant, Money.ofRupees(498)));

        assertThatThrownBy(() -> JournalEntry.create("ref", "unbalanced", postings, CLOCK))
                .isInstanceOf(LedgerValidationException.class)
                .hasMessageContaining("unbalanced");
    }

    @Test
    void rejectsSinglePosting() {
        List<Posting> postings = List.of(Posting.debit(pspClearing, Money.ofRupees(1)));

        assertThatThrownBy(() -> JournalEntry.create("ref", "one leg", postings, CLOCK))
                .isInstanceOf(LedgerValidationException.class)
                .hasMessageContaining("two postings");
    }

    @Test
    void rejectsZeroAmountPosting() {
        assertThatThrownBy(() -> Posting.debit(merchant, Money.ZERO))
                .isInstanceOf(LedgerValidationException.class);
    }

    @Test
    void rejectsBlankReference() {
        assertThatThrownBy(() -> JournalEntry.create(" ", "blank ref", capture(), CLOCK))
                .isInstanceOf(LedgerValidationException.class);
    }

    @Test
    void entryIsNotAffectedByLaterChangesToTheCallersList() {
        List<Posting> postings = new ArrayList<>(capture());
        JournalEntry entry = JournalEntry.create("ref", "copy", postings, CLOCK);

        postings.clear();

        assertThat(entry.postings()).hasSize(3);
        assertThatThrownBy(() -> entry.postings().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void samePostingsInAnyOrderAreRecognised() {
        List<Posting> reversed = new ArrayList<>(capture());
        java.util.Collections.reverse(reversed);

        JournalEntry first = JournalEntry.create("ref-1", "a", capture(), CLOCK);
        JournalEntry second = JournalEntry.create("ref-1", "a", reversed, CLOCK);

        assertThat(first.hasSamePostingsAs(second)).isTrue();
    }

    @Test
    void differentAmountsAreNotTheSamePostings() {
        List<Posting> other = List.of(
                Posting.debit(pspClearing, Money.ofRupees(100)),
                Posting.credit(merchant, Money.ofRupees(100)));

        JournalEntry first = JournalEntry.create("ref-1", "a", capture(), CLOCK);
        JournalEntry second = JournalEntry.create("ref-1", "a", other, CLOCK);

        assertThat(first.hasSamePostingsAs(second)).isFalse();
    }
}