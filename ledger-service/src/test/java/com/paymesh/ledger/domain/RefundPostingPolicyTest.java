package com.paymesh.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.common.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RefundPostingPolicyTest {

    private final UUID clearing = UUID.randomUUID();
    private final UUID merchant = UUID.randomUUID();
    private final UUID fee = UUID.randomUUID();

    private static PaymentRefunded refund(long amount, long feeBack) {
        return PaymentRefunded.of(
                UUID.randomUUID(), UUID.randomUUID(), "merchant-1", "alpha", amount, feeBack, Instant.parse("2026-01-02T10:00:00Z"));
    }

    private List<Posting> postings(PaymentRefunded event) {
        return RefundPostingPolicy.postingsFor(event, clearing, merchant, fee);
    }

    @Test
    void reversesTheMerchantAndFeeSharesAgainstProviderClearing() {
        assertThat(postings(refund(10_000, 200))).containsExactly(
                Posting.debit(merchant, Money.ofPaise(9_800)),
                Posting.debit(fee, Money.ofPaise(200)),
                Posting.credit(clearing, Money.ofPaise(10_000)));
    }

    @Test
    void aFeeFreeRefundHasNoFeeLeg() {
        assertThat(postings(refund(10_000, 0))).containsExactly(
                Posting.debit(merchant, Money.ofPaise(10_000)), Posting.credit(clearing, Money.ofPaise(10_000)));
    }

    @Test
    void aRefundThatIsAllFeeHasNoMerchantLeg() {
        assertThat(postings(refund(100, 100))).containsExactly(
                Posting.debit(fee, Money.ofPaise(100)), Posting.credit(clearing, Money.ofPaise(100)));
    }

    @Test
    void everyCombinationYieldsABalancedEntry() {
        for (long amount : new long[] {1, 2, 99, 100, 10_000, 1_000_000}) {
            for (long feeBack : new long[] {0, 1, amount / 2, amount - 1, amount}) {
                if (feeBack < 0 || feeBack > amount) {
                    continue;
                }
                PaymentRefunded event = refund(amount, feeBack);

                // The aggregate refuses an unbalanced entry, so creating it is the check.
                JournalEntry entry = JournalEntry.create(
                        RefundPostingPolicy.referenceFor(event.refundId()),
                        RefundPostingPolicy.descriptionFor(event),
                        postings(event),
                        Clock.systemUTC());

                assertThat(entry.postings()).hasSizeBetween(2, 3);
            }
        }
    }

    @Test
    void theReferenceIsPerRefundSoARefundIsNeverConfusedWithACapture() {
        UUID refundId = UUID.randomUUID();

        assertThat(RefundPostingPolicy.referenceFor(refundId)).isEqualTo("refund:" + refundId);
        assertThat(RefundPostingPolicy.referenceFor(refundId)).doesNotStartWith("payment:");
    }
}