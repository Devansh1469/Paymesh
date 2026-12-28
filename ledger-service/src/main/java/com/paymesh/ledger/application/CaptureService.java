package com.paymesh.ledger.application;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.CapturePostingPolicy;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Books a captured payment. The same use case serves the Kafka consumer and the HTTP endpoint,
 * so both transports behave identically. Idempotent on the payment: a repeat returns the
 * original entry, and a repeat with different amounts is a conflict.
 */
@Service
public class CaptureService {

    private final AccountDirectory accounts;
    private final LedgerService ledger;

    public CaptureService(AccountDirectory accounts, LedgerService ledger) {
        this.accounts = accounts;
        this.ledger = ledger;
    }

    @Transactional
    public PostingResult record(PaymentCaptured event) {
        // Always in this order, here and in RefundService: concurrent bookings that create the same
        // accounts then queue up behind each other instead of waiting on each other in a circle (deadlock).
        UUID clearing = accounts.ensure(event.provider(), AccountType.PSP_CLEARING).id();
        UUID merchant = accounts.ensure(event.merchantId(), AccountType.MERCHANT).id();
        UUID fee = accounts.ensure(CapturePostingPolicy.PLATFORM_OWNER, AccountType.PLATFORM_FEE).id();

        return ledger.post(new PostEntryCommand(
                CapturePostingPolicy.referenceFor(event.paymentId()),
                CapturePostingPolicy.descriptionFor(event),
                CapturePostingPolicy.postingsFor(event, clearing, merchant, fee)));
    }
}