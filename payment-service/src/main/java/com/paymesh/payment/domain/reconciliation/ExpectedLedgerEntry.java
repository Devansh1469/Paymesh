package com.paymesh.payment.domain.reconciliation;

import com.paymesh.common.money.Money;
import java.util.UUID;

/** Something we recorded as succeeded, which the ledger should therefore hold an entry for. */
public record ExpectedLedgerEntry(
        BreakSubject subject, String ledgerReference, String reference, UUID paymentId, Money amount) {}