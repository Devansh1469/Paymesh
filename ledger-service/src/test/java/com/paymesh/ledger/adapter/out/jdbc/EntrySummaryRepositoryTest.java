package com.paymesh.ledger.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.events.LedgerReferences;
import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.application.CaptureService;
import com.paymesh.ledger.application.RefundService;
import com.paymesh.ledger.domain.EntrySummary;
import com.paymesh.ledger.domain.EntrySummaryRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class EntrySummaryRepositoryTest extends PostgresTestSupport {

    private static final Instant AT = Instant.parse("2026-12-31T10:00:00Z");

    @Autowired
    private EntrySummaryRepository repository;

    @Autowired
    private CaptureService captures;

    @Autowired
    private RefundService refunds;

    private final String merchant = "m-" + UUID.randomUUID();
    private final String provider = "psp-" + UUID.randomUUID().toString().substring(0, 8);

    @Test
    void aCapturesTotalIsItsGrossAmount() {
        UUID payment = UUID.randomUUID();
        captures.record(PaymentCaptured.of(payment, merchant, provider, 49_900, 998, AT));

        assertThat(repository.findByReferences(List.of(LedgerReferences.capture(payment))))
                .containsExactly(new EntrySummary(LedgerReferences.capture(payment), 49_900));
    }

    @Test
    void aRefundsTotalIsTheAmountRefunded() {
        UUID payment = UUID.randomUUID();
        UUID refund = UUID.randomUUID();
        captures.record(PaymentCaptured.of(payment, merchant, provider, 49_900, 998, AT));
        refunds.record(PaymentRefunded.of(refund, payment, merchant, provider, 10_000, 200, AT));

        assertThat(repository.findByReferences(List.of(LedgerReferences.refund(refund))))
                .containsExactly(new EntrySummary(LedgerReferences.refund(refund), 10_000));
    }

    @Test
    void referencesWithoutAnEntryAreAbsentAndAnEmptyAskIsEmpty() {
        UUID payment = UUID.randomUUID();
        captures.record(PaymentCaptured.of(payment, merchant, provider, 100, 2, AT));

        assertThat(repository.findByReferences(List.of(LedgerReferences.capture(payment), "payment:nope")))
                .extracting(EntrySummary::reference).containsExactly(LedgerReferences.capture(payment));
        assertThat(repository.findByReferences(List.of())).isEmpty();
    }

    @Test
    void severalEntriesAreAnsweredTogether() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        captures.record(PaymentCaptured.of(first, merchant, provider, 100, 2, AT));
        captures.record(PaymentCaptured.of(second, merchant, provider, 200, 4, AT));

        assertThat(repository.findByReferences(List.of(LedgerReferences.capture(first), LedgerReferences.capture(second))))
                .containsExactlyInAnyOrder(
                        new EntrySummary(LedgerReferences.capture(first), 100), new EntrySummary(LedgerReferences.capture(second), 200));
    }
}