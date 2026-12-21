package com.paymesh.payment.domain;

import static com.paymesh.payment.domain.PaymentStatus.CREATED;
import static com.paymesh.payment.domain.PaymentStatus.FAILED;
import static com.paymesh.payment.domain.PaymentStatus.PROCESSING;
import static com.paymesh.payment.domain.PaymentStatus.SUCCEEDED;
import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

//Expected rules are defined separately from the enum's switch implementation.
//That matters because if we simply copied the same switch logic into our test, we could accidentally reproduce the same mistake in both places.

class PaymentStatusTest {

    // The specification, written out independently of the switch in the enum.
    private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED = Map.of(
            CREATED, Set.of(PROCESSING),
            PROCESSING, Set.of(SUCCEEDED, FAILED),
            SUCCEEDED, Set.of(),
            FAILED, Set.of());
    //This method generates every possible combination of current and target payment statuses.
    static Stream<Arguments> everyPair() {
        return Stream.of(PaymentStatus.values())
                .flatMap(from -> Stream.of(PaymentStatus.values()).map(to -> Arguments.of(from, to)));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("everyPair")
    void transitionMatchesTheSpecification(PaymentStatus from, PaymentStatus to) {
        assertThat(from.canTransitionTo(to)).isEqualTo(ALLOWED.get(from).contains(to));
    }

    @Test
    void onlySucceededAndFailedAreTerminal() {
        assertThat(Stream.of(PaymentStatus.values()).filter(PaymentStatus::isTerminal))
                .containsExactlyInAnyOrder(SUCCEEDED, FAILED);
    }
}