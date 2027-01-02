package com.paymesh.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.events.LedgerReferences;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerReferencesContractTest {

    @Test
    void theLedgerBooksUnderTheReferencesReconciliationLooksFor() {
        UUID id = UUID.randomUUID();

        assertThat(CapturePostingPolicy.referenceFor(id)).isEqualTo(LedgerReferences.capture(id));
        assertThat(RefundPostingPolicy.referenceFor(id)).isEqualTo(LedgerReferences.refund(id));
    }
}