package com.paymesh.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedLedgerGateway;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubLedger;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.ledger.CaptureEntry;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The relay is driven by hand (its timer is off in tests), with time passed in explicitly. */
@Import({StubProviders.class, StubLedger.class})
class LedgerRelayTest extends PostgresTestSupport {

    @Autowired
    private PaymentService payments;

    @Autowired
    private SwitchableProviderSelector selector;

    @Autowired
    private LedgerRelay relay;

    @Autowired
    private ScriptedLedgerGateway ledger;

    @Autowired
    private JdbcClient jdbc;

    private final String merchant = "m-" + UUID.randomUUID();

    @BeforeEach
    void approveEverything() {
        selector.use(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a-ref")));
    }

    private Payment pay() {
        return payments.create(new CreatePaymentCommand(
                        "key-" + UUID.randomUUID(), merchant, Money.ofRupees(499), PaymentMethod.UPI))
                .view()
                .payment();
    }

    private Map<String, Object> outboxRow(UUID paymentId) {
        return jdbc.sql("""
                        SELECT status, attempts, last_error, fee_paise FROM ledger_outbox WHERE payment_id = :id
                        """)
                .param("id", paymentId)
                .query()
                .singleRow();
    }

    @Test
    void aSucceededPaymentAlwaysHasALedgerEntryQueued() {
        Payment payment = pay();

        assertThat(outboxRow(payment.id())).containsEntry("status", "PENDING").containsEntry("fee_paise", 998L);
    }

    @Test
    void aFailedPaymentQueuesNothing() {
        selector.use(ScriptedProvider.returning("alpha", new ChargeOutcome.Declined("NO_FUNDS")));

        Payment payment = pay();

        long rows = jdbc.sql("SELECT count(*) FROM ledger_outbox WHERE payment_id = :id")
                .param("id", payment.id())
                .query(Long.class)
                .single();
        assertThat(rows).isZero();
    }

    @Test
    void deliversTheCaptureOnceAndMarksItDone() {
        Payment payment = pay();

        relay.runOnce();
        relay.runOnce();

        assertThat(ledger.receivedFor(payment.id())).singleElement().satisfies(entry -> {
            assertThat(entry.provider()).isEqualTo("alpha");
            assertThat(entry.merchantId()).isEqualTo(merchant);
            assertThat(entry.gross()).isEqualTo(Money.ofPaise(49_900));
            assertThat(entry.fee()).isEqualTo(Money.ofPaise(998));
            assertThat(entry.reference()).isEqualTo("payment:" + payment.id() + ":capture");
        });
        assertThat(outboxRow(payment.id())).containsEntry("status", "DONE");
    }

    @Test
    void retriesWithBackoffWhileTheLedgerIsUnavailable() {
        Payment payment = pay();
        ledger.script(payment.id(), new LedgerOutcome.Unavailable("HTTP 503"));
        Instant t0 = Instant.now();

        relay.runOnce(t0);
        assertThat(outboxRow(payment.id()))
                .containsEntry("status", "PENDING")
                .containsEntry("attempts", 1)
                .containsEntry("last_error", "HTTP 503");

        relay.runOnce(t0); // same instant: the backoff has not elapsed, so nothing is due
        assertThat(ledger.receivedFor(payment.id())).hasSize(1);

        relay.runOnce(t0.plus(Duration.ofHours(1)));
        assertThat(ledger.receivedFor(payment.id())).hasSize(2);
        assertThat(outboxRow(payment.id())).containsEntry("status", "DONE");
    }

    @Test
    void aRejectedEntryIsDeadLetteredAndNeverRetried() {
        Payment payment = pay();
        ledger.script(payment.id(), new LedgerOutcome.Rejected("HTTP 409"));
        Instant t0 = Instant.now();

        relay.runOnce(t0);
        relay.runOnce(t0.plus(Duration.ofDays(1)));

        assertThat(outboxRow(payment.id())).containsEntry("status", "DEAD").containsEntry("last_error", "HTTP 409");
        assertThat(ledger.receivedFor(payment.id())).hasSize(1);
    }

    @Test
    void theEntryIsIdenticalOnEveryRetry() {
        Payment payment = pay();
        ledger.script(payment.id(), new LedgerOutcome.Unavailable("timeout"));
        Instant t0 = Instant.now();

        relay.runOnce(t0);
        relay.runOnce(t0.plus(Duration.ofHours(1)));

        // Same reference and amounts each time: the ledger can safely treat the second as a replay.
        assertThat(ledger.receivedFor(payment.id())).extracting(CaptureEntry::reference).containsOnly(
                "payment:" + payment.id() + ":capture");
        assertThat(ledger.receivedFor(payment.id()).get(0)).isEqualTo(ledger.receivedFor(payment.id()).get(1));
    }
}