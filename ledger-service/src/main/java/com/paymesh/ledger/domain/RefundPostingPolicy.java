package com.paymesh.ledger.domain;

import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.common.money.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * How a refund is booked: the exact reverse of a capture, in proportion.
 *
 * <pre>
 * DEBIT   MERCHANT(merchant)       refund - feeRefund   the merchant gives back its share
 * DEBIT   PLATFORM_FEE(paymesh)    feeRefund            the platform gives back its share of the fee
 * CREDIT  PSP_CLEARING(provider)   refund               the provider now owes us less
 * </pre>
 *
 * Zero-amount legs are left out, because the ledger rejects them. The entry always balances: the two
 * debits add up to the refund, which is the credit.
 */
public final class RefundPostingPolicy {

    private RefundPostingPolicy() {}

    /** Per refund, not per payment: a payment can be refunded many times, and each refund is retried on its own. */
    public static String referenceFor(UUID refundId) {
        return "refund:" + refundId;
    }

    public static String descriptionFor(PaymentRefunded event) {
        return "Refund %s of payment %s via %s".formatted(event.refundId(), event.paymentId(), event.provider());
    }

    public static List<Posting> postingsFor(
            PaymentRefunded event, UUID clearingAccount, UUID merchantAccount, UUID feeAccount) {
        Money refund = Money.ofPaise(event.refundPaise());
        Money feeBack = Money.ofPaise(event.feeRefundPaise());
        Money merchantShare = refund.minus(feeBack);

        List<Posting> postings = new ArrayList<>(3);
        if (merchantShare.paise() > 0) {
            postings.add(Posting.debit(merchantAccount, merchantShare));
        }
        if (feeBack.paise() > 0) {
            postings.add(Posting.debit(feeAccount, feeBack));
        }
        postings.add(Posting.credit(clearingAccount, refund));
        return postings;
    }
}