package com.paymesh.psp.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PspSimulatorSettlementTest {

    private static final PspConfig HEALTHY = new PspConfig(0, 0, 0, 0, PspMode.UP);
    private static final Instant T0 = Instant.parse("2026-12-31T10:00:00Z");
    private static final Instant FROM = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant TO = Instant.parse("2027-01-01T00:00:00Z");

    private final MutableClock clock = new MutableClock(T0);
    private final PspSimulator simulator = new PspSimulator(new Random(7), millis -> {}, clock);

    private static List<String> rows(String file) {
        return file.lines().filter(line -> line.startsWith("CHARGE,") || line.startsWith("REFUND,")).toList();
    }

    private String fileFor(String psp) {
        return simulator.settlement(psp, FROM, TO);
    }

    private String approvedCharge(String psp, String reference, long amount) {
        simulator.configure(psp, HEALTHY);
        return simulator.charge(psp, new ChargeRequest(reference, amount)).pspReference();
    }

    @Test
    void anApprovedChargeAppearsInTheFileWithOurReferenceItsOwnAndTheTime() {
        String pspReference = approvedCharge("alpha", "pay-1:1", 49_900);

        assertThat(rows(fileFor("alpha"))).containsExactly("CHARGE,pay-1:1," + pspReference + ",49900,2026-12-31T10:00:00Z");
    }

    @Test
    void askingAgainWithTheSameReferenceListsTheChargeOnlyOnce() {
        approvedCharge("alpha", "pay-1:1", 49_900);
        simulator.charge("alpha", new ChargeRequest("pay-1:1", 49_900));
        simulator.charge("alpha", new ChargeRequest("pay-1:1", 49_900));

        assertThat(rows(fileFor("alpha"))).hasSize(1);
    }

    @Test
    void declinedAndFailedChargesAreNotMoneyAndAreNotListed() {
        simulator.configure("alpha", new PspConfig(0, 100, 0, 0, PspMode.UP));
        simulator.charge("alpha", new ChargeRequest("declined-1", 100));
        simulator.configure("alpha", new PspConfig(100, 0, 0, 0, PspMode.UP));
        assertThatThrownBy(() -> simulator.charge("alpha", new ChargeRequest("failed-1", 100)))
                .isInstanceOf(PspUnavailableException.class);

        assertThat(rows(fileFor("alpha"))).isEmpty();
    }

    @Test
    void aRefundAppearsOnceItHasBeenMadeAndNotWhenItWasRefused() {
        String charge = approvedCharge("alpha", "pay-1:1", 10_000);
        simulator.refund("alpha", new RefundRequest("refund-1", charge, 4_000));
        simulator.refund("alpha", new RefundRequest("refund-1", charge, 4_000)); // a repeat
        simulator.refund("alpha", new RefundRequest("refund-2", charge, 7_000)); // more than is left: refused

        assertThat(rows(fileFor("alpha"))).hasSize(2)
                .anyMatch(row -> row.startsWith("CHARGE,pay-1:1,"))
                .anyMatch(row -> row.startsWith("REFUND,refund-1,simref_") && row.contains(",4000,"))
                .noneMatch(row -> row.contains("refund-2"));
    }

    @Test
    void eachProviderListsOnlyItsOwnMoney() {
        approvedCharge("alpha", "pay-1:1", 100);
        approvedCharge("bravo", "pay-2:1", 200);

        assertThat(rows(fileFor("alpha"))).singleElement().asString().contains("pay-1:1");
        assertThat(rows(fileFor("bravo"))).singleElement().asString().contains("pay-2:1");
    }

    @Test
    void theWindowDecidesWhichEventsAreInTheFile() {
        approvedCharge("alpha", "early:1", 100);
        clock.advance(Duration.ofHours(30)); // into the next day
        approvedCharge("alpha", "late:1", 200);

        assertThat(rows(fileFor("alpha"))).singleElement().asString().contains("early:1");
        assertThat(rows(simulator.settlement("alpha", TO, TO.plus(Duration.ofDays(1))))).singleElement().asString().contains("late:1");
    }

    @Test
    void aLostResponseHidesTheChargeFromTheCallerButNotFromTheFile() {
        simulator.configure("alpha", new PspConfig(0, 0, 0, 0, PspMode.UP, 100));

        assertThatThrownBy(() -> simulator.charge("alpha", new ChargeRequest("pay-1:1", 12_345)))
                .isInstanceOf(PspUnavailableException.class)
                .hasMessageContaining("lost the response");

        assertThat(rows(fileFor("alpha"))).singleElement().asString().contains("pay-1:1").contains(",12345,");
        assertThat(simulator.events("alpha")).hasSize(1);
    }

    @Test
    void askingAgainAfterALostResponseGetsTheOriginalAnswerAndNoSecondCharge() {
        simulator.configure("alpha", new PspConfig(0, 0, 0, 0, PspMode.UP, 100));
        assertThatThrownBy(() -> simulator.charge("alpha", new ChargeRequest("pay-1:1", 12_345)))
                .isInstanceOf(PspUnavailableException.class);

        ChargeResponse retry = simulator.charge("alpha", new ChargeRequest("pay-1:1", 12_345));

        assertThat(retry.status()).isEqualTo(ChargeResponse.Status.APPROVED);
        assertThat(rows(fileFor("alpha"))).hasSize(1);
    }

    @Test
    void aProviderThatLosesNoResponsesNeverHidesACharge() {
        simulator.configure("alpha", HEALTHY);

        assertThat(simulator.charge("alpha", new ChargeRequest("pay-1:1", 100)).status()).isEqualTo(ChargeResponse.Status.APPROVED);
    }

    @Test
    void lostResponsesOnlyAffectApprovedChargesAndAreAShareOfThem() {
        simulator.configure("alpha", new PspConfig(0, 0, 0, 0, PspMode.UP, 50));
        int lost = 0;
        for (int i = 0; i < 2_000; i++) {
            try {
                simulator.charge("alpha", new ChargeRequest("pay-" + i + ":1", 100));
            } catch (PspUnavailableException e) {
                lost++;
            }
        }

        assertThat(lost).isBetween(850, 1_150);
        assertThat(simulator.events("alpha")).hasSize(2_000); // every one of them was charged, lost or not
    }

    @Test
    void aSettlementFaultChangesTheFileAndClearingItRestoresIt() {
        approvedCharge("alpha", "pay-1:1", 100);
        simulator.setSettlementFaults("alpha", new SettlementFaults(java.util.Set.of("pay-1:1"), null, null, false));
        assertThat(rows(fileFor("alpha"))).isEmpty();

        simulator.clearSettlementFaults("alpha");

        assertThat(rows(fileFor("alpha"))).hasSize(1);
    }

    @Test
    void aFaultOnOneProviderLeavesTheOthersFilesAlone() {
        approvedCharge("alpha", "pay-1:1", 100);
        approvedCharge("bravo", "pay-2:1", 200);
        simulator.setSettlementFaults("alpha", new SettlementFaults(null, null, null, true));

        assertThat(fileFor("alpha")).doesNotContain("END,");
        assertThat(fileFor("bravo")).contains("END,1,200,0");
    }

    @Test
    void theWindowMustBeSensible() {
        assertThatThrownBy(() -> simulator.settlement("alpha", TO, FROM)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> simulator.settlement("alpha", FROM, FROM)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> simulator.settlement("alpha", FROM, FROM.plus(Duration.ofDays(32))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anUnknownProviderHasNoFile() {
        assertThatThrownBy(() -> simulator.settlement("nope", FROM, TO)).isInstanceOf(UnknownPspException.class);
        assertThatThrownBy(() -> simulator.events("nope")).isInstanceOf(UnknownPspException.class);
    }

    @Test
    void aLostResponsePercentageMustBeBetweenZeroAndOneHundred() {
        assertThatThrownBy(() -> new PspConfig(0, 0, 0, 0, PspMode.UP, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PspConfig(0, 0, 0, 0, PspMode.UP, 101)).isInstanceOf(IllegalArgumentException.class);
    }
}