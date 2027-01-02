package com.paymesh.payment.application.reconciliation;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.ledger.LedgerOutboxRepository;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderDirectory;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import com.paymesh.payment.domain.reconciliation.BreakRepository;
import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.BreakSubject;
import com.paymesh.payment.domain.reconciliation.BreakType;
import com.paymesh.payment.domain.reconciliation.ProviderReversal;
import com.paymesh.payment.domain.reconciliation.ProviderReversalRepository;
import com.paymesh.payment.domain.reconciliation.ReconciliationBreak;
import com.paymesh.payment.domain.reconciliation.ResolutionAction;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Lists breaks and lets an operator resolve them. Nothing here runs by itself: a person decides. */
@Service
public class BreakService {

    private final BreakRepository breaks;
    private final ProviderReversalRepository reversals;
    private final LedgerOutboxRepository outbox;
    private final ProviderDirectory providers;
    private final ReconciliationMetrics metrics;
    private final TransactionTemplate tx;
    private final Clock clock;

    public BreakService(
            BreakRepository breaks,
            ProviderReversalRepository reversals,
            LedgerOutboxRepository outbox,
            ProviderDirectory providers,
            ReconciliationMetrics metrics,
            TransactionTemplate tx,
            Clock clock) {
        this.breaks = breaks;
        this.reversals = reversals;
        this.outbox = outbox;
        this.providers = providers;
        this.metrics = metrics;
        this.tx = tx;
        this.clock = clock;
    }

    public ReconciliationBreak get(UUID id) {
        return breaks.findById(id).orElseThrow(() -> new ReconciliationNotFoundException("break", id));
    }

    public List<ReconciliationBreak> list(BreakStatus status, String provider, BreakType type, int limit) {
        return breaks.list(status, provider, type, Math.max(1, Math.min(limit, 200)));
    }

    public ReconciliationBreak resolve(UUID id, ResolveCommand command) {
        ReconciliationBreak found = get(id);
        if (found.status() != BreakStatus.OPEN) {
            throw new BreakConflictException("break %s is %s, not open".formatted(id, found.status()));
        }
        switch (command.action()) {
            case ACKNOWLEDGE -> close(found, "ACKNOWLEDGED", command);
            case REPUBLISH -> republish(found, command);
            case REVERSE_CHARGE -> reverse(found, command);
        }
        metrics.resolved(command.action());
        return get(id);
    }

    private void close(ReconciliationBreak found, String resolution, ResolveCommand command) {
        if (!breaks.resolve(found.id(), resolution, command.resolvedBy(), command.note(), clock.instant())) {
            throw new BreakConflictException("break %s was resolved by someone else first".formatted(found.id()));
        }
    }

    private void republish(ReconciliationBreak found, ResolveCommand command) {
        if (found.type() != BreakType.MISSING_IN_LEDGER) {
            throw new ResolutionNotAllowedException("only a MISSING_IN_LEDGER break can be republished, not " + found.type());
        }
        Instant now = clock.instant();
        boolean requeued = found.subject() == BreakSubject.CHARGE
                ? outbox.requeueCapture(UUID.fromString(found.reference()), now)
                : outbox.requeueRefund(UUID.fromString(found.reference()), now);
        if (!requeued) {
            throw new BreakConflictException("nothing to republish: the event is still queued, or was never recorded");
        }
        // The break stays open. The next run clears it if the ledger now has the entry, and raises it again if not.
        breaks.recordAction(found.id(), ResolutionAction.REPUBLISH, now);
    }

    /**
     * Refunds a stray charge at the provider that made it. The reversal's reference is derived from the break, so
     * asking twice (a retry, or two operators) reaches the provider as one request, which it answers once.
     */
    private void reverse(ReconciliationBreak found, ResolveCommand command) {
        if (found.subject() != BreakSubject.CHARGE || found.type() != BreakType.UNCONFIRMED) {
            throw new ResolutionNotAllowedException(
                    "only an UNCONFIRMED charge can be reversed: we know it is ours. A %s %s can only be acknowledged"
                            .formatted(found.type(), found.subject()));
        }
        if (found.paymentId() == null || found.pspReference() == null || found.actualPaise() == null) {
            throw new ResolutionNotAllowedException("this break lacks what a reversal needs (payment, provider reference, amount)");
        }
        PaymentProvider provider = providers.find(found.provider())
                .orElseThrow(() -> new ResolutionNotAllowedException("provider " + found.provider() + " is not configured"));
        String reference = ProviderReversal.referenceFor(found.id());

        RefundOutcome outcome = provider.refund(new RefundRequest(
                reference, found.paymentId(), found.pspReference(), Money.ofPaise(found.actualPaise())));
        switch (outcome) {
            case RefundOutcome.Refunded refunded -> tx.executeWithoutResult(status -> {
                // Recorded first, so the provider's own file never shows a refund we know nothing about.
                reversals.insert(new ProviderReversal(reference, found.id(), found.provider(), found.pspReference(),
                        refunded.pspReference(), found.actualPaise(), clock.instant()));
                close(found, "REVERSED", command);
            });
            case RefundOutcome.Rejected rejected -> throw new BreakConflictException(
                    "%s refused the reversal (%s). Nothing was changed; acknowledge the break if it is handled some other way"
                            .formatted(found.provider(), rejected.reason()));
            case RefundOutcome.Unavailable unavailable -> throw new UpstreamUnavailableException(
                    "%s could not be reached (%s). Nothing was changed; try again".formatted(found.provider(), unavailable.reason()));
        }
    }
}