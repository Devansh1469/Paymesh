package com.paymesh.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.events.LedgerReferences;
import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CapturePostingPolicyTest {

    private final UUID clearing = UUID.randomUUID();
    private final UUID merchant = UUID.randomUUID();
    private final UUID fee = UUID.randomUUID();

    private static PaymentCaptured capture(long gross, long feePaise) {
        return PaymentCaptured.of(UUID.randomUUID(), "merchant-1", "alpha", gross, feePaise, Instant.parse("2026-01-01T10:00:00Z"));
    }

    private List<Posting> postings(PaymentCaptured event) {
        return CapturePostingPolicy.postingsFor(event, clearing, merchant, fee);
    }

    @Test
    void booksProviderClearingMerchantAndFee() {
        assertThat(postings(capture(49_900, 998))).containsExactly(
                Posting.debit(clearing, Money.ofPaise(49_900)),
                Posting.credit(merchant, Money.ofPaise(48_902)),
                Posting.credit(fee, Money.ofPaise(998)));
    }

    @Test
    void aFeeFreeCaptureHasNoFeeLeg() {
        assertThat(postings(capture(49_900, 0))).containsExactly(
                Posting.debit(clearing, Money.ofPaise(49_900)), Posting.credit(merchant, Money.ofPaise(49_900)));
    }

    @Test
    void aCaptureThatIsAllFeeHasNoMerchantLeg() {
        assertThat(postings(capture(100, 100))).containsExactly(
                Posting.debit(clearing, Money.ofPaise(100)), Posting.credit(fee, Money.ofPaise(100)));
    }

    @Test
    void everyCombinationYieldsABalancedEntry() {
        Clock clock = Clock.systemUTC();
        for (long gross : new long[] {1, 2, 99, 100, 49_900, 1_000_000}) {
            for (long feePaise : new long[] {0, 1, gross / 2, gross - 1, gross}) {
                if (feePaise < 0 || feePaise > gross) {
                    continue;
                }
                PaymentCaptured event = capture(gross, feePaise);

                // The aggregate refuses an unbalanced entry, so creating it is the check.
                JournalEntry entry = JournalEntry.create(
                        CapturePostingPolicy.referenceFor(event.paymentId()),
                        CapturePostingPolicy.descriptionFor(event),
                        postings(event),
                        clock);

                assertThat(entry.postings()).isNotEmpty();
            }
        }
    }

    @Test
    void theReferenceIsDerivedFromThePaymentAlone() {
        UUID payment = UUID.randomUUID();

       assertThat(CapturePostingPolicy.referenceFor(payment))
        .isEqualTo(LedgerReferences.capture(payment));
    }
}