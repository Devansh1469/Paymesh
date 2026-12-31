package com.paymesh.payment.domain.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.Test;

class DeliveryBackoffTest {

    private final DeliveryBackoff backoff = new DeliveryBackoff(Duration.ofSeconds(5), Duration.ofHours(1));

    /** A generator that always answers the same, so the jitter is known: 0.5 means "exactly the middle". */
    private static java.util.random.RandomGenerator fixed(double value) {
        return new Random() {
            @Override
            public double nextDouble() {
                return value;
            }
        };
    }

    @Test
    void doublesWithEveryAttempt() {
        assertThat(backoff.delay(1, fixed(0.5))).isEqualTo(Duration.ofSeconds(5));
        assertThat(backoff.delay(2, fixed(0.5))).isEqualTo(Duration.ofSeconds(10));
        assertThat(backoff.delay(3, fixed(0.5))).isEqualTo(Duration.ofSeconds(20));
        assertThat(backoff.delay(6, fixed(0.5))).isEqualTo(Duration.ofSeconds(160));
    }

    @Test
    void neverExceedsTheCapHoweverManyAttempts() {
        assertThat(backoff.delay(20, fixed(0.99))).isLessThanOrEqualTo(Duration.ofHours(1));
        assertThat(backoff.delay(1_000, fixed(0.99))).isEqualTo(Duration.ofHours(1));
        assertThat(backoff.delay(Integer.MAX_VALUE, fixed(0.99))).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void spreadsEachDelayByTwentyPercentEitherWay() {
        assertThat(backoff.delay(3, fixed(0.0))).isEqualTo(Duration.ofSeconds(16)); // 80% of 20 s
        assertThat(backoff.delay(3, fixed(0.5))).isEqualTo(Duration.ofSeconds(20));
        assertThat(backoff.delay(3, fixed(0.999))).isBetween(Duration.ofMillis(23_900), Duration.ofSeconds(24));
    }

    @Test
    void realJitterStaysInsideTheBand() {
        Random random = new Random(3);
        for (int trial = 0; trial < 5_000; trial++) {
            Duration delay = backoff.delay(4, random); // 40 s before jitter
            assertThat(delay).isBetween(Duration.ofSeconds(32), Duration.ofSeconds(48));
        }
    }

    @Test
    void anAttemptNumberBelowOneIsTreatedAsTheFirst() {
        assertThat(backoff.delay(0, fixed(0.5))).isEqualTo(Duration.ofSeconds(5));
        assertThat(backoff.delay(-3, fixed(0.5))).isEqualTo(Duration.ofSeconds(5));
    }
}