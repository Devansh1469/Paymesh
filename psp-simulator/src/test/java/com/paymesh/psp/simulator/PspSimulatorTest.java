package com.paymesh.psp.simulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PspSimulatorTest {

    private static final PspConfig HEALTHY = new PspConfig(0, 0, 0, 0, PspMode.UP);

    private final List<Long> sleeps = new ArrayList<>();
    private final PspSimulator simulator = new PspSimulator(new Random(7), sleeps::add);

    private static ChargeRequest request(String reference) {
        return new ChargeRequest(reference, 49_900);
    }

    @Test
    void approvesWhenNoFaultsAreConfigured() {
        simulator.configure("alpha", HEALTHY);

        ChargeResponse response = simulator.charge("alpha", request("r-1"));

        assertThat(response.status()).isEqualTo(ChargeResponse.Status.APPROVED);
        assertThat(response.pspReference()).startsWith("sim_");
    }

    @Test
    void failsTechnicallyWhenErrorRateIsTotal() {
        simulator.configure("alpha", new PspConfig(100, 0, 0, 0, PspMode.UP));

        assertThatThrownBy(() -> simulator.charge("alpha", request("r-1")))
                .isInstanceOf(PspUnavailableException.class);
    }

    @Test
    void declinesWhenDeclineRateIsTotal() {
        simulator.configure("alpha", new PspConfig(0, 100, 0, 0, PspMode.UP));

        ChargeResponse response = simulator.charge("alpha", request("r-1"));

        assertThat(response.status()).isEqualTo(ChargeResponse.Status.DECLINED);
        assertThat(response.declineReason()).isNotBlank();
    }

    @Test
    void downPspFailsEvenWithoutErrorRate() {
        simulator.configure("alpha", new PspConfig(0, 0, 0, 0, PspMode.DOWN));

        assertThatThrownBy(() -> simulator.charge("alpha", request("r-1")))
                .isInstanceOf(PspUnavailableException.class);
    }

    @Test
    void sameReferenceAlwaysGetsTheSameAnswer() {
        simulator.configure("alpha", new PspConfig(0, 50, 0, 0, PspMode.UP));
        ChargeResponse first = simulator.charge("alpha", request("r-1"));

        for (int i = 0; i < 50; i++) {
            assertThat(simulator.charge("alpha", request("r-1"))).isEqualTo(first);
        }
    }

    @Test
    void technicalErrorsAreNotRemembered() {
        simulator.configure("alpha", new PspConfig(100, 0, 0, 0, PspMode.UP));
        assertThatThrownBy(() -> simulator.charge("alpha", request("r-1")))
                .isInstanceOf(PspUnavailableException.class);

        simulator.configure("alpha", HEALTHY);

        assertThat(simulator.charge("alpha", request("r-1")).status()).isEqualTo(ChargeResponse.Status.APPROVED);
    }

    @Test
    void appliesTheConfiguredLatency() {
        simulator.configure("alpha", new PspConfig(0, 0, 250, 250, PspMode.UP));

        simulator.charge("alpha", request("r-1"));

        assertThat(sleeps).containsExactly(250L);
    }

    @Test
    void errorRateRoughlyMatchesConfiguration() {
        simulator.configure("alpha", new PspConfig(30, 0, 0, 0, PspMode.UP));
        int errors = 0;

        for (int i = 0; i < 10_000; i++) {
            try {
                simulator.charge("alpha", request("r-" + i));
            } catch (PspUnavailableException e) {
                errors++;
            }
        }

        assertThat(errors).isBetween(2_700, 3_300);
    }

    @Test
    void unknownPspIsRejected() {
        assertThatThrownBy(() -> simulator.charge("nope", request("r-1"))).isInstanceOf(UnknownPspException.class);
    }

    @Test
    void rejectsInconsistentConfiguration() {
        assertThatThrownBy(() -> new PspConfig(80, 40, 0, 0, PspMode.UP)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PspConfig(0, 0, 10, 5, PspMode.UP)).isInstanceOf(IllegalArgumentException.class);
    }
}