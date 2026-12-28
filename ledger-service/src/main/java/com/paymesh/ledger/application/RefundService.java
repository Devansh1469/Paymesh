package com.paymesh.ledger.application;

import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.CapturePostingPolicy;
import com.paymesh.ledger.domain.RefundPostingPolicy;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Books a refund. Idempotent on the refund: a repeat returns the original entry, and a repeat with
 * different amounts is a conflict. The ledger does not check the refund against the capture: the
 * payment service is the authority on how much may be refunded (it holds the payment's lock), and
 * reconciliation compares the two sides afterwards. Booking is additive, so a refund that arrives
 * before its capture leaves the same final balances, only briefly negative.
 */
@Service
public class RefundService {

    private final AccountDirectory accounts;
    private final LedgerService ledger;

    public RefundService(AccountDirectory accounts, LedgerService ledger) {
        this.accounts = accounts;
        this.ledger = ledger;
    }

    @Transactional
    public PostingResult record(PaymentRefunded event) {
        // Same account order as CaptureService; see the note there.
        UUID clearing = accounts.ensure(event.provider(), AccountType.PSP_CLEARING).id();
        UUID merchant = accounts.ensure(event.merchantId(), AccountType.MERCHANT).id();
        UUID fee = accounts.ensure(CapturePostingPolicy.PLATFORM_OWNER, AccountType.PLATFORM_FEE).id();

        return ledger.post(new PostEntryCommand(
                RefundPostingPolicy.referenceFor(event.refundId()),
                RefundPostingPolicy.descriptionFor(event),
                RefundPostingPolicy.postingsFor(event, clearing, merchant, fee)));
    }
}