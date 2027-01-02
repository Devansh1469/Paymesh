package com.paymesh.payment.application.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.events.LedgerReferences;
import com.paymesh.payment.Concurrently;
import com.paymesh.payment.ReconciliationFixture;
import com.paymesh.payment.StubLedgerReader;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.BreakSubject;
import com.paymesh.payment.domain.reconciliation.BreakType;
import com.paymesh.payment.domain.reconciliation.ChargeReferences;
import com.paymesh.payment.domain.reconciliation.ReconciliationBreak;
import com.paymesh.payment.domain.reconciliation.ReconciliationRun;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

@Import({StubProviders.class, StubLedgerReader.class})
class ReconciliationServiceTest extends ReconciliationFixture {

    private final String alpha = providerName();
    private final String bravo = providerName();

    /** The marquee case: alpha charged the customer but its answer was lost, so the payment failed over to bravo. */
    @Test
    void aChargeWhoseResponseWasLostIsFoundWhileTheHonestProviderShowsNothing() {
        Payment payment = pay(49_900, losingResponses(alpha), approving(bravo));
        ledgerReader.has(LedgerReferences.capture(payment.id()), 49_900);
        UUID alphaFile = importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));
        UUID bravoFile = importFile(bravo, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 2), 49_900)));

        ReconciliationRun alphaRun = run(alphaFile);
        ReconciliationRun bravoRun = run(bravoFile);

        assertThat(alphaRun.ledgerChecked()).isTrue();
        assertThat(alphaRun.opened()).isEqualTo(1);
        assertThat(open(alpha)).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.UNCONFIRMED);
            assertThat(b.subject()).isEqualTo(BreakSubject.CHARGE);
            assertThat(b.reference()).isEqualTo(ChargeReferences.forAttempt(payment.id(), 1));
            assertThat(b.paymentId()).isEqualTo(payment.id());
            assertThat(b.ourState()).isEqualTo("UNAVAILABLE");
            assertThat(b.actualPaise()).isEqualTo(49_900);
        });
        assertThat(bravoRun.found()).isZero();
        assertThat(open(bravo)).isEmpty(); // the honest provider, and the ledger, agree with us
    }

    @Test
    void runningAgainNeverDuplicatesAndAFixedFileClearsTheBreak() {
        Payment payment = pay(49_900, losingResponses(alpha), approving(bravo));
        UUID broken = importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));
        run(broken);

        ReconciliationRun again = run(broken);

        assertThat(again.opened()).isZero();
        assertThat(again.found()).isEqualTo(1);
        assertThat(open(alpha)).hasSize(1);

        // A corrected file for the same window no longer lists the charge.
        UUID corrected = importFile(alpha, List.of());
        ReconciliationRun fixed = run(corrected);

        assertThat(fixed.cleared()).isEqualTo(1);
        assertThat(open(alpha)).isEmpty();
    }

    @Test
    void everyKindOfFaultProducesItsOwnBreak() {
        Payment listedWrong = pay(20_000, approving(alpha));
        Payment notListed = pay(10_000, approving(alpha));
        UUID file = importFile(alpha, List.of(
                chargeLine(ChargeReferences.forAttempt(listedWrong.id(), 1), 19_000), // the provider says another amount
                chargeLine("ghost-1", 777))); // money we never asked for
        ledgerReader.has(LedgerReferences.capture(listedWrong.id()), 20_000);
        ledgerReader.has(LedgerReferences.capture(notListed.id()), 10_000);

        run(file);

        assertThat(open(alpha)).extracting(ReconciliationBreak::type)
                .containsExactlyInAnyOrder(BreakType.AMOUNT_MISMATCH, BreakType.UNKNOWN, BreakType.MISSING_AT_PROVIDER);
        assertThat(open(alpha)).filteredOn(b -> b.type() == BreakType.MISSING_AT_PROVIDER)
                .singleElement().extracting(ReconciliationBreak::reference).isEqualTo(ChargeReferences.forAttempt(notListed.id(), 1));
    }

    @Test
    void aSuccessTheLedgerDoesNotHoldIsMissingInTheLedgerAndAWrongTotalIsAMismatch() {
        Payment missing = pay(49_900, approving(alpha));
        Payment wrong = pay(10_000, approving(alpha));
        ledgerReader.has(LedgerReferences.capture(wrong.id()), 9_000);
        UUID file = importFile(alpha, List.of(
                chargeLine(ChargeReferences.forAttempt(missing.id(), 1), 49_900), chargeLine(ChargeReferences.forAttempt(wrong.id(), 1), 10_000)));

        run(file);

        assertThat(open(alpha)).extracting(ReconciliationBreak::type)
                .containsExactlyInAnyOrder(BreakType.MISSING_IN_LEDGER, BreakType.LEDGER_AMOUNT_MISMATCH);
    }

    @Test
    void aLedgerBreakClearsOnceTheLedgerCatchesUp() {
        Payment payment = pay(49_900, approving(alpha));
        UUID file = importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));
        run(file);
        assertThat(open(alpha)).singleElement().extracting(ReconciliationBreak::type).isEqualTo(BreakType.MISSING_IN_LEDGER);

        ledgerReader.has(LedgerReferences.capture(payment.id()), 49_900);
        ReconciliationRun later = run(file);

        assertThat(later.cleared()).isEqualTo(1);
        assertThat(open(alpha)).isEmpty();
    }

    @Test
    void whenTheLedgerCannotBeReadTheRunSaysSoAndNeverCallsItAllClear() {
        Payment payment = pay(49_900, approving(alpha));
        UUID file = importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));
        run(file); // raises MISSING_IN_LEDGER

        ledgerReader.setDown(true);
        ReconciliationRun blind = run(file);

        assertThat(blind.ledgerChecked()).isFalse();
        assertThat(blind.cleared()).isZero();
        assertThat(open(alpha)).singleElement().extracting(ReconciliationBreak::type).isEqualTo(BreakType.MISSING_IN_LEDGER);
    }

    @Test
    void youngSuccessesAreNotExpectedInTheLedgerUnderTheConfiguredMargin() {
        Payment payment = pay(49_900, approving(alpha));
        UUID file = importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));

        ReconciliationRun run = reconciliation.run(file, null); // the configured margins: 10 minutes

        assertThat(run.marginSeconds()).isEqualTo(600);
        assertThat(open(alpha)).isEmpty(); // the payment is seconds old, so booking may simply not have happened yet
    }

    @Test
    void manyRunsOfTheSameFileAtOnceLeaveExactlyOneBreak() throws Exception {
        Payment payment = pay(49_900, losingResponses(alpha), approving(bravo));
        UUID file = importFile(alpha, List.of(chargeLine(ChargeReferences.forAttempt(payment.id(), 1), 49_900)));

        List<ReconciliationRun> runs = Concurrently.run(8, () -> run(file));

        assertThat(open(alpha)).hasSize(1);
        assertThat(runs.stream().mapToInt(ReconciliationRun::opened).sum()).isEqualTo(1);
    }

    @Test
    void theMarginMustBeSensibleAndTheFileMustExist() {
    directory.use(approving(alpha));
    UUID file = importFile(alpha, List.of());

    assertThatThrownBy(() -> reconciliation.run(file, -1))
            .isInstanceOf(ResolutionNotAllowedException.class);
    assertThatThrownBy(() -> reconciliation.run(file, 3601))
            .isInstanceOf(ResolutionNotAllowedException.class);
    assertThatThrownBy(() -> reconciliation.run(UUID.randomUUID(), 0))
            .isInstanceOf(ReconciliationNotFoundException.class);
}

    @Test
    void runsAreKeptAndCanBeListedPerProvider() {
    directory.use(approving(alpha));
    UUID file = importFile(alpha, List.of());
    ReconciliationRun run = run(file);

    assertThat(reconciliation.getRun(run.id())).isEqualTo(run);
    assertThat(reconciliation.listRuns(alpha, 10))
            .extracting(ReconciliationRun::id)
            .contains(run.id());
    assertThat(breaks.list(BreakStatus.OPEN, alpha, null, 10)).isEmpty();
}
}