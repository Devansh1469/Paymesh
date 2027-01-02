package com.paymesh.payment.application.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.events.LedgerReferences;
import com.paymesh.common.money.Money;
import com.paymesh.payment.ReconciliationFixture;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubLedgerReader;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.BreakType;
import com.paymesh.payment.domain.reconciliation.ChargeReferences;
import com.paymesh.payment.domain.reconciliation.ReconciliationBreak;
import com.paymesh.payment.domain.reconciliation.ResolutionAction;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import({StubProviders.class, StubLedgerReader.class})
class BreakServiceTest extends ReconciliationFixture {

    @Autowired
    private JdbcClient jdbc;

    private final String alpha = providerName();
    private final String bravo = providerName();
    private final ScriptedProvider alphaProvider = losingResponses(alpha);

    private Payment lostPayment;

    private ReconciliationBreak strayCharge() {
        lostPayment = pay(49_900, alphaProvider, approving(bravo));
        directory.use(alphaProvider, approving(bravo));
        run(importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(lostPayment.id(), 1), 49_900))));
        return open(alpha).get(0);
    }

    private static ResolveCommand command(ResolutionAction action, String note) {
        return new ResolveCommand(action, note, "alice");
    }

    @Test
    void reversingAStrayChargeRefundsItAtTheProviderThatMadeItAndResolvesTheBreak() {
        ReconciliationBreak stray = strayCharge();

        ReconciliationBreak resolved = breaks.resolve(stray.id(), command(ResolutionAction.REVERSE_CHARGE, "customer was charged but the payment failed over"));

        assertThat(resolved.status()).isEqualTo(BreakStatus.RESOLVED);
        assertThat(resolved.resolution()).isEqualTo("REVERSED");
        assertThat(resolved.resolvedBy()).isEqualTo("alice");
        assertThat(resolved.resolutionNote()).contains("failed over");
        RefundRequest sent = alphaProvider.refundRequests().get(0);
        assertThat(sent.reference()).isEqualTo("reversal:" + stray.id());
        assertThat(sent.chargeReference()).isEqualTo(stray.pspReference()); // the provider's own reference for the charge
        assertThat(sent.amount()).isEqualTo(Money.ofPaise(49_900));
        assertThat(jdbc.sql("SELECT amount_paise FROM provider_reversals WHERE break_id = :id").param("id", stray.id()).query(Long.class).single())
                .isEqualTo(49_900);
    }

    @Test
    void aBreakResolvedOnceCannotBeResolvedAgainAndTheProviderIsNotAskedTwice() {
        ReconciliationBreak stray = strayCharge();
        breaks.resolve(stray.id(), command(ResolutionAction.REVERSE_CHARGE, "first"));

        assertThatThrownBy(() -> breaks.resolve(stray.id(), command(ResolutionAction.REVERSE_CHARGE, "second")))
                .isInstanceOf(BreakConflictException.class).hasMessageContaining("RESOLVED");

        assertThat(alphaProvider.refundRequests()).hasSize(1);
    }

    @Test
    void aProviderThatCannotBeReachedChangesNothingAndTheActionCanBeTriedAgain() {
        ReconciliationBreak stray = strayCharge();
        alphaProvider.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));

        assertThatThrownBy(() -> breaks.resolve(stray.id(), command(ResolutionAction.REVERSE_CHARGE, "try")))
                .isInstanceOf(UpstreamUnavailableException.class);

        assertThat(breaks.get(stray.id()).status()).isEqualTo(BreakStatus.OPEN);
        assertThat(jdbc.sql("SELECT count(*) FROM provider_reversals WHERE break_id = :id").param("id", stray.id()).query(Long.class).single()).isZero();

        alphaProvider.refundingWith(new RefundOutcome.Refunded("refund-ref"));
        assertThat(breaks.resolve(stray.id(), command(ResolutionAction.REVERSE_CHARGE, "again")).status()).isEqualTo(BreakStatus.RESOLVED);
        assertThat(alphaProvider.refundRequests().get(1).reference()).isEqualTo(alphaProvider.refundRequests().get(0).reference());
    }

    @Test
    void aProviderThatRefusesTheReversalLeavesTheBreakOpenAndSaysWhy() {
        ReconciliationBreak stray = strayCharge();
        alphaProvider.refundingWith(new RefundOutcome.Rejected("UNKNOWN_CHARGE"));

        assertThatThrownBy(() -> breaks.resolve(stray.id(), command(ResolutionAction.REVERSE_CHARGE, "try")))
                .isInstanceOf(BreakConflictException.class).hasMessageContaining("UNKNOWN_CHARGE");

        assertThat(breaks.get(stray.id()).status()).isEqualTo(BreakStatus.OPEN);
    }

    @Test
    void onlyAnUnconfirmedChargeCanBeReversed() {
        Payment payment = pay(10_000, approving(alpha));
        run(importFile(alpha, List.of(chargeLine("ghost-1", 777))));
        ReconciliationBreak unknown = open(alpha).stream().filter(b -> b.type() == BreakType.UNKNOWN).findFirst().orElseThrow();

        assertThatThrownBy(() -> breaks.resolve(unknown.id(), command(ResolutionAction.REVERSE_CHARGE, "try")))
                .isInstanceOf(ResolutionNotAllowedException.class).hasMessageContaining("only an UNCONFIRMED charge");
        assertThat(payment.id()).isNotNull();
    }

    @Test
    void acknowledgingClosesAnyOpenBreakButNeedsANoteAndAWho() {
        Payment payment = pay(10_000, approving(alpha));
        run(importFile(alpha, List.of(chargeLine("ghost-1", 777))));
        ReconciliationBreak unknown = open(alpha).stream().filter(b -> b.type() == BreakType.UNKNOWN).findFirst().orElseThrow();

        assertThatThrownBy(() -> command(ResolutionAction.ACKNOWLEDGE, " ")).isInstanceOf(ResolutionNotAllowedException.class);
        assertThatThrownBy(() -> new ResolveCommand(ResolutionAction.ACKNOWLEDGE, "ok", " ")).isInstanceOf(ResolutionNotAllowedException.class);
        assertThatThrownBy(() -> new ResolveCommand(ResolutionAction.ACKNOWLEDGE, "x".repeat(501), "alice")).isInstanceOf(ResolutionNotAllowedException.class);

        ReconciliationBreak resolved = breaks.resolve(unknown.id(), command(ResolutionAction.ACKNOWLEDGE, "another system's charge, confirmed with the provider"));
        assertThat(resolved.status()).isEqualTo(BreakStatus.RESOLVED);
        assertThat(resolved.resolution()).isEqualTo("ACKNOWLEDGED");
        assertThat(payment.id()).isNotNull();
    }

    @Test
    void anAcknowledgedBreakStaysResolvedWhenTheNextRunStillFindsIt() {
        pay(10_000, approving(alpha));
        UUID file = importFile(alpha, List.of(chargeLine("ghost-1", 777)));
        run(file);
        ReconciliationBreak unknown = open(alpha).stream().filter(b -> b.type() == BreakType.UNKNOWN).findFirst().orElseThrow();
        breaks.resolve(unknown.id(), command(ResolutionAction.ACKNOWLEDGE, "known"));

        run(file);

        assertThat(breaks.get(unknown.id()).status()).isEqualTo(BreakStatus.RESOLVED);
        assertThat(open(alpha).stream().filter(b -> b.type() == BreakType.UNKNOWN)).isEmpty();
    }

    @Test
    void aReversalWeMadeIsKnownToTheNextRunSoTheProvidersRefundLineIsNotAMystery() {
        ReconciliationBreak stray = strayCharge();
        breaks.resolve(stray.id(), command(ResolutionAction.REVERSE_CHARGE, "reversed"));
        ledgerReader.has(LedgerReferences.capture(lostPayment.id()), 49_900);

        // The provider's later file lists the stray charge and our reversal of it.
        UUID next = importFile(alpha, List.of(
                chargeLine(ChargeReferences.forAttempt(lostPayment.id(), 1), 49_900),
                refundLine("reversal:" + stray.id(), 49_900)));
        run(next);

        assertThat(open(alpha)).isEmpty(); // the stray charge stays resolved, and the reversal is recognised
        assertThat(breaks.get(stray.id()).status()).isEqualTo(BreakStatus.RESOLVED);
    }

    @Test
    void republishingPutsADeliveredCaptureBackInTheQueueAndLeavesTheBreakOpen() {
        Payment payment = pay(49_900, approving(alpha));
        jdbc.sql("UPDATE ledger_outbox SET status = 'DONE', completed_at = now() WHERE kind = 'CAPTURE' AND payment_id = :id")
                .param("id", payment.id()).update();
        run(importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900))));
        ReconciliationBreak missing = open(alpha).stream().filter(b -> b.type() == BreakType.MISSING_IN_LEDGER).findFirst().orElseThrow();

        ReconciliationBreak after = breaks.resolve(missing.id(), command(ResolutionAction.REPUBLISH, null));

        assertThat(after.status()).isEqualTo(BreakStatus.OPEN);
        assertThat(after.lastAction()).isEqualTo("REPUBLISH");
        assertThat(jdbc.sql("SELECT status FROM ledger_outbox WHERE kind = 'CAPTURE' AND payment_id = :id").param("id", payment.id())
                .query(String.class).single()).isEqualTo("PENDING");
        // Once the ledger has it, the next run clears the break by itself.
        ledgerReader.has(LedgerReferences.capture(payment.id()), 49_900);
        run(importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900), chargeLine("extra-1", 1))));
        assertThat(open(alpha).stream().filter(b -> b.type() == BreakType.MISSING_IN_LEDGER)).isEmpty();
    }

    @Test
    void republishingNeedsAMissingInLedgerBreakAndSomethingToRepublish() {
        Payment payment = pay(49_900, approving(alpha));
        UUID file = importFile(alpha, List.of(chargeLine("ghost-1", 777), chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));
        run(file);
        ReconciliationBreak unknown = open(alpha).stream().filter(b -> b.type() == BreakType.UNKNOWN).findFirst().orElseThrow();
        ReconciliationBreak missing = open(alpha).stream().filter(b -> b.type() == BreakType.MISSING_IN_LEDGER).findFirst().orElseThrow();

        assertThatThrownBy(() -> breaks.resolve(unknown.id(), command(ResolutionAction.REPUBLISH, null)))
                .isInstanceOf(ResolutionNotAllowedException.class);
        assertThatThrownBy(() -> breaks.resolve(missing.id(), command(ResolutionAction.REPUBLISH, null))) // the capture is still PENDING in the outbox
                .isInstanceOf(BreakConflictException.class).hasMessageContaining("nothing to republish");
    }

    @Test
    void unknownBreaksAreNotFound() {
        assertThatThrownBy(() -> breaks.get(UUID.randomUUID())).isInstanceOf(ReconciliationNotFoundException.class);
        assertThatThrownBy(() -> breaks.resolve(UUID.randomUUID(), command(ResolutionAction.ACKNOWLEDGE, "x"))).isInstanceOf(ReconciliationNotFoundException.class);
    }

    private String refundLine(String reference, long paise) {
        return com.paymesh.payment.SettlementFiles.refund(reference, "simref_" + reference.replace(':', '-'), paise, java.time.Instant.now());
    }
}