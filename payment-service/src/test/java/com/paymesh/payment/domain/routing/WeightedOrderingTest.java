package com.paymesh.payment.domain.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class WeightedOrderingTest {

    @Test
    void returnsEveryItemExactlyOnce() {
        List<String> ordered = WeightedOrdering.order(List.of("a", "b", "c"), item -> 1.0, new Random(1));

        assertThat(ordered).containsExactlyInAnyOrder("a", "b", "c");
    }

    @Test
    void aHeavierItemComesFirstProportionallyMoreOften() {
        Map<String, Double> weights = Map.of("a", 0.9, "b", 0.1);
        Random random = new Random(42);
        int aFirst = 0;

        for (int i = 0; i < 10_000; i++) {
            if (WeightedOrdering.order(List.of("a", "b"), weights::get, random).get(0).equals("a")) {
                aFirst++;
            }
        }

        // Expected 9,000, with a standard deviation of about 30.
        assertThat(aFirst).isBetween(8_700, 9_300);
    }

    @Test
    void equalWeightsGiveEveryItemAnEvenChanceOfComingFirst() {
        Random random = new Random(7);
        int[] firsts = new int[3];
        List<String> items = List.of("a", "b", "c");

        for (int i = 0; i < 9_000; i++) {
            firsts[items.indexOf(WeightedOrdering.order(items, item -> 1.0, random).get(0))]++;
        }

        for (int count : firsts) {
            assertThat(count).isBetween(2_700, 3_300);
        }
    }

    @Test
    void theSameSeedGivesTheSameOrder() {
        List<String> items = List.of("a", "b", "c", "d");

        assertThat(WeightedOrdering.order(items, item -> 1.0, new Random(5)))
                .isEqualTo(WeightedOrdering.order(items, item -> 1.0, new Random(5)));
    }

    @Test
    void rejectsAWeightThatIsNotPositive() {
        assertThatThrownBy(() -> WeightedOrdering.order(List.of("a"), item -> 0.0, new Random(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}