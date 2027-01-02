package com.paymesh.payment.domain.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ChargeReferencesTest {

    @Test
    void aReferenceRoundTrips() {
        UUID id = UUID.randomUUID();

        assertThat(ChargeReferences.parse(ChargeReferences.forAttempt(id, 3))).contains(new ChargeReferences.Parsed(id, 3));
        assertThat(ChargeReferences.forAttempt(id, 1)).isEqualTo(id + ":1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ghost-1", ":1", "not-a-uuid:1", "11111111-1111-1111-1111-111111111111", "11111111-1111-1111-1111-111111111111:0",
            "11111111-1111-1111-1111-111111111111:x", "1-1-1-1-1:1", "reversal:11111111-1111-1111-1111-111111111111"})
    void anythingThatIsNotOursIsNotParsed(String reference) {
        assertThat(ChargeReferences.parse(reference)).isEmpty();
    }
}