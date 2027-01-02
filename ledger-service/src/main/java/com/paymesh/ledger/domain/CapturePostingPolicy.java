package com.paymesh.ledger.domain;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.money.Money;
import com.paymesh.common.events.LedgerReferences;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * How a captured payment is booked. This is the ledger's rule and nobody else's:
 *
 * <pre>
 * DEBIT   PSP_CLEARING(provider)   gross   what the provider now owes us
 * CREDIT  MERCHANT(merchant)       net     what we now owe the merchant (gross - fee)
 * CREDIT  PLATFORM_FEE(paymesh)    fee     our income
 * </pre>
 *
 * Zero-amount legs are left out (the ledger rejects them), so a fee-free capture has two postings.
 */
public final class CapturePostingPolicy {

    /** Owner of the single account that collects platform fees. */
    public static final String PLATFORM_OWNER = "paymesh";

    private CapturePostingPolicy() {}

    /** Deterministic, so a redelivered capture hits the ledger's duplicate check instead of posting twice. */
    // public static String referenceFor(UUID paymentId) {
    //     return "payment:" + paymentId + ":capture";
    // }
    public static String referenceFor(UUID paymentId) {
    return LedgerReferences.capture(paymentId);
}

    public static String descriptionFor(PaymentCaptured event) {
        return "Capture of payment %s via %s".formatted(event.paymentId(), event.provider());
    }

    public static List<Posting> postingsFor(
            PaymentCaptured event, UUID clearingAccount, UUID merchantAccount, UUID feeAccount) {
        Money gross = Money.ofPaise(event.grossPaise());
        Money fee = Money.ofPaise(event.feePaise());
        Money net = gross.minus(fee);

        List<Posting> postings = new ArrayList<>(3);
        postings.add(Posting.debit(clearingAccount, gross));
        if (net.paise() > 0) {
            postings.add(Posting.credit(merchantAccount, net));
        }
        if (fee.paise() > 0) {
            postings.add(Posting.credit(feeAccount, fee));
        }
        return postings;
    }
}