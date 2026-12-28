package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.payment.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CooldownGateTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final CooldownGate gate = new CooldownGate(clock, Duration.ofSeconds(5));

    @Test
    void startsOpen() {
        assertThat(gate.allowed()).isTrue();
        assertThat(gate.allowed()).isTrue();
    }

    @Test
    void aFailureClosesItForTheWholeCooldown() {
        gate.recordFailure();

        assertThat(gate.allowed()).isFalse();
        clock.advance(Duration.ofSeconds(4));
        assertThat(gate.allowed()).isFalse();
    }

    @Test
    void afterTheCooldownExactlyOneCallerMayProbe() {
        gate.recordFailure();
        clock.advance(Duration.ofSeconds(5));

        assertThat(gate.allowed()).isTrue();
        assertThat(gate.allowed()).isFalse();
    }

    @Test
    void aSuccessfulProbeReopensTheGate() {
        gate.recordFailure();
        clock.advance(Duration.ofSeconds(5));
        assertThat(gate.allowed()).isTrue();

        gate.recordSuccess();

        assertThat(gate.allowed()).isTrue();
        assertThat(gate.allowed()).isTrue();
    }

    @Test
    void aFailedProbeStartsAnotherCooldown() {
        gate.recordFailure();
        clock.advance(Duration.ofSeconds(5));
        assertThat(gate.allowed()).isTrue();

        gate.recordFailure();

        clock.advance(Duration.ofSeconds(4));
        assertThat(gate.allowed()).isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(gate.allowed()).isTrue();
    }

    @Test
    void isCoolingDownReadsTheStateWithoutChangingIt() {
        assertThat(gate.isCoolingDown()).isFalse();

        gate.recordFailure();
        assertThat(gate.isCoolingDown()).isTrue();
        assertThat(gate.isCoolingDown()).isTrue(); // reading does not consume the probe

        clock.advance(Duration.ofSeconds(5));
        assertThat(gate.isCoolingDown()).isFalse();
        assertThat(gate.allowed()).isTrue(); // the probe is still available to a real caller
    }
}