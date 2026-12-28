package com.paymesh.psp.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PspSimulatorRefundTest {

    private static final PspConfig HEALTHY = new PspConfig(0, 0, 0, 0, PspMode.UP);

    private final List<Long> sleeps = new ArrayList<>();
    private final PspSimulator simulator = new PspSimulator(new Random(7), sleeps::add);

    private String approvedCharge(String psp, String reference, long amount) {
        simulator.configure(psp, HEALTHY);
        ChargeResponse charge = simulator.charge(psp, new ChargeRequest(reference, amount));
        assertThat(charge.status()).isEqualTo(ChargeResponse.Status.APPROVED);
        return charge.pspReference();
    }

    private RefundResponse refund(String psp, String reference, String chargeReference, long amount) {
        return simulator.refund(psp, new RefundRequest(reference, chargeReference, amount));
    }

    @Test
    void refundsAnApprovedCharge() {
        String charge = approvedCharge("alpha", "c-1", 10_000);

        RefundResponse response = refund("alpha", "r-1", charge, 4_000);

        assertThat(response.status()).isEqualTo(RefundResponse.Status.REFUNDED);
        assertThat(response.pspReference()).startsWith("simref_");
    }

    @Test
    void partialRefundsAddUpToTheChargeButNotBeyond() {
        String charge = approvedCharge("alpha", "c-1", 10_000);

        assertThat(refund("alpha", "r-1", charge, 6_000).status()).isEqualTo(RefundResponse.Status.REFUNDED);
        assertThat(refund("alpha", "r-2", charge, 4_000).status()).isEqualTo(RefundResponse.Status.REFUNDED);

        RefundResponse tooMuch = refund("alpha", "r-3", charge, 1);
        assertThat(tooMuch.status()).isEqualTo(RefundResponse.Status.REJECTED);
        assertThat(tooMuch.rejectReason()).isEqualTo("EXCEEDS_CHARGE");
    }

    @Test
    void aRefundOfMoreThanTheChargeIsRejected() {
        String charge = approvedCharge("alpha", "c-1", 10_000);

        RefundResponse response = refund("alpha", "r-1", charge, 10_001);

        assertThat(response.status()).isEqualTo(RefundResponse.Status.REJECTED);
        assertThat(response.rejectReason()).isEqualTo("EXCEEDS_CHARGE");
    }

    @Test
    void aChargeThatWasNeverMadeCannotBeRefunded() {
        simulator.configure("alpha", HEALTHY);

        RefundResponse response = refund("alpha", "r-1", "sim_unknown", 100);

        assertThat(response.status()).isEqualTo(RefundResponse.Status.REJECTED);
        assertThat(response.rejectReason()).isEqualTo("UNKNOWN_CHARGE");
    }

    @Test
    void aChargeMadeAtAnotherProviderCannotBeRefundedHere() {
        String charge = approvedCharge("alpha", "c-1", 10_000);
        simulator.configure("bravo", HEALTHY);

        assertThat(refund("bravo", "r-1", charge, 100).rejectReason()).isEqualTo("UNKNOWN_CHARGE");
    }

    @Test
    void aDeclinedChargeCannotBeRefunded() {
        simulator.configure("alpha", new PspConfig(0, 100, 0, 0, PspMode.UP));
        ChargeResponse declined = simulator.charge("alpha", new ChargeRequest("c-1", 10_000));

        assertThat(refund("alpha", "r-1", declined.pspReference(), 100).rejectReason()).isEqualTo("UNKNOWN_CHARGE");
    }

    @Test
    void aRepeatedReferenceGetsTheOriginalAnswerAndRefundsNothingTwice() {
        String charge = approvedCharge("alpha", "c-1", 10_000);
        RefundResponse first = refund("alpha", "r-1", charge, 6_000);

        assertThat(refund("alpha", "r-1", charge, 6_000)).isEqualTo(first);

        // Had the repeat been refunded again, only 4,000 would be left and this 4,000 refund would still pass.
        // It passes because the repeat consumed nothing; one more paise proves the cap is exactly 10,000.
        assertThat(refund("alpha", "r-2", charge, 4_000).status()).isEqualTo(RefundResponse.Status.REFUNDED);
        assertThat(refund("alpha", "r-3", charge, 1).status()).isEqualTo(RefundResponse.Status.REJECTED);
    }

    @Test
    void aRejectionIsAlsoRememberedSoItDoesNotChangeLater() {
        simulator.configure("alpha", HEALTHY);
        RefundResponse rejected = refund("alpha", "r-1", "sim_unknown", 100);

        assertThat(refund("alpha", "r-1", "sim_unknown", 100)).isEqualTo(rejected);
    }

    @Test
    void aDownProviderFailsRefundsToo() {
        String charge = approvedCharge("alpha", "c-1", 10_000);
        simulator.configure("alpha", new PspConfig(0, 0, 0, 0, PspMode.DOWN));

        assertThatThrownBy(() -> refund("alpha", "r-1", charge, 100)).isInstanceOf(PspUnavailableException.class);
    }

    @Test
    void technicalErrorsAreNotRememberedSoARetrySucceeds() {
        String charge = approvedCharge("alpha", "c-1", 10_000);
        simulator.configure("alpha", new PspConfig(100, 0, 0, 0, PspMode.UP));
        assertThatThrownBy(() -> refund("alpha", "r-1", charge, 100)).isInstanceOf(PspUnavailableException.class);

        simulator.configure("alpha", HEALTHY);

        assertThat(refund("alpha", "r-1", charge, 100).status()).isEqualTo(RefundResponse.Status.REFUNDED);
    }

    @Test
    void appliesTheConfiguredLatency() {
        String charge = approvedCharge("alpha", "c-1", 10_000);
        simulator.configure("alpha", new PspConfig(0, 0, 250, 250, PspMode.UP));
        sleeps.clear();

        refund("alpha", "r-1", charge, 100);

        assertThat(sleeps).containsExactly(250L);
    }

    @Test
    void anUnknownProviderIsRejected() {
        assertThatThrownBy(() -> refund("nope", "r-1", "sim_x", 100)).isInstanceOf(UnknownPspException.class);
    }
}