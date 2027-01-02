package com.paymesh.payment.domain.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementMatcherTest {

    private static final Instant FROM = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant TO = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant NOON = Instant.parse("2026-12-31T12:00:00Z");
    private static final Duration MARGIN = Duration.ofMinutes(10);

    private final SettlementMatcher matcher = new SettlementMatcher();
    private final UUID payment = UUID.randomUUID();
    private final String ref = payment + ":1";
    private final UUID refundId = UUID.randomUUID();

    private static SettlementLine chargeLine(String reference, long paise) {
        return new SettlementLine(SettlementRecordType.CHARGE, reference, "sim_" + reference, Money.ofPaise(paise), NOON);
    }

    private static SettlementLine refundLine(String reference, long paise) {
        return new SettlementLine(SettlementRecordType.REFUND, reference, "simref_" + reference, Money.ofPaise(paise), NOON);
    }

    private OurCharge ours(AttemptState state, long paise, Instant at) {
        return new OurCharge(ref, payment, 1, state, Money.ofPaise(paise), at);
    }

    private List<FoundBreak> match(List<SettlementLine> lines, Map<String, OurCharge> charges, Map<String, OurRefund> refunds,
            List<OurCharge> approved, List<OurRefund> succeeded) {
        return matcher.match(new SettlementMatcher.Input("alpha", FROM, TO, MARGIN, lines, charges, refunds, approved, succeeded));
    }

    private List<FoundBreak> charges(SettlementLine line, OurCharge ours) {
        return match(List.of(line), Map.of(ref, ours), Map.of(), List.of(), List.of());
    }

    @Test
    void everythingAgreeingProducesNoBreaks() {
        OurCharge approved = ours(AttemptState.APPROVED, 49_900, NOON);
        OurRefund refund = new OurRefund(refundId.toString(), RefundStatus.SUCCEEDED, Money.ofPaise(5_000), NOON, false);

        assertThat(match(List.of(chargeLine(ref, 49_900), refundLine(refundId.toString(), 5_000)),
                Map.of(ref, approved), Map.of(refund.reference(), refund), List.of(approved), List.of(refund))).isEmpty();
    }

    @Test
    void aChargeTheProviderMadeThatWeRecordedAsNoAnswerIsUnconfirmed() {
        List<FoundBreak> found = charges(chargeLine(ref, 49_900), ours(AttemptState.UNAVAILABLE, 49_900, NOON));

        assertThat(found).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.UNCONFIRMED);
            assertThat(b.subject()).isEqualTo(BreakSubject.CHARGE);
            assertThat(b.reference()).isEqualTo(ref);
            assertThat(b.paymentId()).isEqualTo(payment);
            assertThat(b.pspReference()).isEqualTo("sim_" + ref); // a reversal needs the provider's own reference
            assertThat(b.ourState()).isEqualTo("UNAVAILABLE");
            assertThat(b.expectedPaise()).isEqualTo(49_900);
            assertThat(b.actualPaise()).isEqualTo(49_900);
            assertThat(b.detail()).contains("UNAVAILABLE");
        });
    }

    @Test
    void aChargeTheProviderMadeThatWeRecordedAsDeclinedIsUnconfirmedToo() {
        assertThat(charges(chargeLine(ref, 100), ours(AttemptState.DECLINED, 100, NOON))).singleElement()
                .satisfies(b -> assertThat(b.type()).isEqualTo(BreakType.UNCONFIRMED));
    }

    @Test
    void aChargeForAnAttemptWhoseOutcomeWeNeverSavedIsUnconfirmedAndSaysSo() {
        assertThat(charges(chargeLine(ref, 100), ours(AttemptState.UNRECORDED, 100, null))).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.UNCONFIRMED);
            assertThat(b.detail()).contains("no record");
        });
    }

    @Test
    void aChargeWeHaveNoPaymentForIsUnknown() {
        List<FoundBreak> found = match(List.of(chargeLine("ghost-1", 777)), Map.of(), Map.of(), List.of(), List.of());

        assertThat(found).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.UNKNOWN);
            assertThat(b.expectedPaise()).isNull();
            assertThat(b.actualPaise()).isEqualTo(777);
            assertThat(b.paymentId()).isNull();
        });
    }

    @Test
    void differentAmountsForAnApprovedChargeAreAMismatch() {
        assertThat(charges(chargeLine(ref, 49_000), ours(AttemptState.APPROVED, 49_900, NOON))).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.AMOUNT_MISMATCH);
            assertThat(b.expectedPaise()).isEqualTo(49_900);
            assertThat(b.actualPaise()).isEqualTo(49_000);
        });
    }

    @Test
    void anApprovedAttemptTheProviderDoesNotListIsMissingAtTheProvider() {
        OurCharge approved = ours(AttemptState.APPROVED, 49_900, NOON);

        assertThat(match(List.of(), Map.of(), Map.of(), List.of(approved), List.of())).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.MISSING_AT_PROVIDER);
            assertThat(b.subject()).isEqualTo(BreakSubject.CHARGE);
            assertThat(b.reference()).isEqualTo(ref);
            assertThat(b.actualPaise()).isNull();
        });
    }

    @Test
    void recordsNearTheEdgeOfTheWindowAreNotExpectedInTheFile() {
        OurCharge justAfterStart = ours(AttemptState.APPROVED, 100, FROM.plusSeconds(60));
        OurCharge justBeforeEnd = new OurCharge(UUID.randomUUID() + ":1", UUID.randomUUID(), 1, AttemptState.APPROVED, Money.ofPaise(100), TO.minusSeconds(60));
        OurCharge insideAtTheMargin = new OurCharge(UUID.randomUUID() + ":1", UUID.randomUUID(), 1, AttemptState.APPROVED, Money.ofPaise(100), FROM.plus(MARGIN));
        OurCharge justOutsideTheMargin = new OurCharge(UUID.randomUUID() + ":1", UUID.randomUUID(), 1, AttemptState.APPROVED, Money.ofPaise(100), TO.minus(MARGIN));

        List<FoundBreak> found = match(List.of(), Map.of(), Map.of(), List.of(justAfterStart, justBeforeEnd, insideAtTheMargin, justOutsideTheMargin), List.of());

        // Expected: the one at exactly FROM + margin (inclusive) and nothing at TO - margin (exclusive).
        assertThat(found).extracting(FoundBreak::reference).containsExactly(insideAtTheMargin.reference());
    }

    @Test
    void aChargeListedNearTheEdgeIsStillMatchedByReferenceWhateverItsTime() {
        OurCharge nearEdge = ours(AttemptState.APPROVED, 100, FROM.plusSeconds(5));

        assertThat(match(List.of(chargeLine(ref, 100)), Map.of(ref, nearEdge), Map.of(), List.of(nearEdge), List.of())).isEmpty();
    }

    @Test
    void aRefundTheProviderMadeThatWeHaveNotRecordedAsSucceededIsUnconfirmed() {
        OurRefund pending = new OurRefund(refundId.toString(), RefundStatus.PENDING, Money.ofPaise(5_000), NOON, false);

        assertThat(match(List.of(refundLine(refundId.toString(), 5_000)), Map.of(), Map.of(pending.reference(), pending), List.of(), List.of()))
                .singleElement().satisfies(b -> {
                    assertThat(b.type()).isEqualTo(BreakType.UNCONFIRMED);
                    assertThat(b.subject()).isEqualTo(BreakSubject.REFUND);
                    assertThat(b.ourState()).isEqualTo("PENDING");
                });
    }

    @Test
    void aRefundWeNeverAskedForIsUnknown() {
        assertThat(match(List.of(refundLine(UUID.randomUUID().toString(), 5_000)), Map.of(), Map.of(), List.of(), List.of()))
                .singleElement().satisfies(b -> {
                    assertThat(b.type()).isEqualTo(BreakType.UNKNOWN);
                    assertThat(b.subject()).isEqualTo(BreakSubject.REFUND);
                });
    }

    @Test
    void refundsWithDifferentAmountsAreAMismatchAndASucceededRefundNotListedIsMissing() {
        OurRefund refund = new OurRefund(refundId.toString(), RefundStatus.SUCCEEDED, Money.ofPaise(5_000), NOON, false);

        assertThat(match(List.of(refundLine(refundId.toString(), 4_000)), Map.of(), Map.of(refund.reference(), refund), List.of(), List.of()))
                .singleElement().satisfies(b -> assertThat(b.type()).isEqualTo(BreakType.AMOUNT_MISMATCH));
        assertThat(match(List.of(), Map.of(), Map.of(), List.of(), List.of(refund))).singleElement().satisfies(b -> {
            assertThat(b.type()).isEqualTo(BreakType.MISSING_AT_PROVIDER);
            assertThat(b.subject()).isEqualTo(BreakSubject.REFUND);
        });
    }

    @Test
    void aReversalWeRecordedMatchesTheRefundLineTheProviderListsForIt() {
        String reference = "reversal:" + UUID.randomUUID();
        OurRefund reversal = new OurRefund(reference, RefundStatus.SUCCEEDED, Money.ofPaise(12_345), NOON, true);

        assertThat(match(List.of(refundLine(reference, 12_345)), Map.of(), Map.of(reference, reversal), List.of(), List.of(reversal))).isEmpty();
    }

    @Test
    void severalProblemsAreAllReportedAndEachHasItsOwnKey() {
        String other = UUID.randomUUID() + ":1";
        List<FoundBreak> found = match(
                List.of(chargeLine(ref, 100), chargeLine("ghost-1", 50), chargeLine(other, 70)),
                Map.of(ref, ours(AttemptState.UNAVAILABLE, 100, NOON),
                        other, new OurCharge(other, UUID.randomUUID(), 1, AttemptState.APPROVED, Money.ofPaise(71), NOON)),
                Map.of(), List.of(), List.of());

        assertThat(found).extracting(FoundBreak::type)
                .containsExactlyInAnyOrder(BreakType.UNCONFIRMED, BreakType.UNKNOWN, BreakType.AMOUNT_MISMATCH);
        assertThat(found).extracting(FoundBreak::key).doesNotHaveDuplicates();
    }

    @Test
    void aBreakKeyIdentifiesTheProviderSubjectTypeAndReference() {
        FoundBreak charge = charges(chargeLine(ref, 100), ours(AttemptState.UNAVAILABLE, 100, NOON)).get(0);

        assertThat(charge.key()).isEqualTo("alpha|CHARGE|UNCONFIRMED|" + ref);
    }
}