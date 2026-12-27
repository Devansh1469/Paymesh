package com.paymesh.ledger.application;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountRepository;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.CapturePostingPolicy;
import com.paymesh.ledger.domain.ConflictException;
import java.time.Clock;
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

    private final AccountRepository accounts;
    private final LedgerService ledger;
    private final Clock clock;

    public CaptureService(AccountRepository accounts, LedgerService ledger, Clock clock) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.clock = clock;
    }

    @Transactional
    public PostingResult record(PaymentCaptured event) {
        // Always in this order: concurrent captures that create the same accounts then queue up
        // behind each other instead of waiting on each other in a circle (deadlock).
        UUID clearing = ensureAccount(event.provider(), AccountType.PSP_CLEARING).id();
        UUID merchant = ensureAccount(event.merchantId(), AccountType.MERCHANT).id();
        UUID fee = ensureAccount(CapturePostingPolicy.PLATFORM_OWNER, AccountType.PLATFORM_FEE).id();

        return ledger.post(new PostEntryCommand(
                CapturePostingPolicy.referenceFor(event.paymentId()),
                CapturePostingPolicy.descriptionFor(event),
                CapturePostingPolicy.postingsFor(event, clearing, merchant, fee)));
    }

    /**
     * Uses the repository directly, not LedgerService.openAccount: a conflict caught here is an
     * ordinary lost race, and must not pass through a transactional proxy that would mark this
     * whole transaction rollback-only.
     */
    private Account ensureAccount(String ownerRef, AccountType type) {
        return accounts.findByOwnerAndType(ownerRef, type).orElseGet(() -> {
            Account account = Account.open(ownerRef, type, clock);
            try {
                accounts.insert(account);
                return account;
            } catch (ConflictException lostRace) {
                // Another capture created it between our lookup and our insert.
                return accounts.findByOwnerAndType(ownerRef, type).orElseThrow(
                        () -> new IllegalStateException(type + " account for '" + ownerRef + "' conflicts but cannot be found"));
            }
        });
    }
}