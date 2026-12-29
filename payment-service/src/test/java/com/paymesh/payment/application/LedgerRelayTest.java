package com.paymesh.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedLedgerGateway;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubLedger;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.refund.Refund;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The relay is driven by hand (its timer is off in tests), with time passed in
 * explicitly.
 */
@Import({ StubProviders.class, StubLedger.class })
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

    @Autowired
    private RefundService refundService;

    private final String merchant = "m-" + UUID.randomUUID();

    @BeforeEach
    void approveEverything() {
        selector.use(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a-ref")));
    }

    @AfterEach
    void theTransportIsBackUp() {
        ledger.setOutage(false); // the gateway is shared by every test in this context
    }

        /**
     * The database is shared by every test class, and the relay claims every due row in it, oldest first.
     * Other tests leave rows leased or backed off for minutes, and tests here move the clock forward by an
     * hour, so those leftovers would come due and crowd this test's own row out of the batch. Draining at a
     * time far ahead delivers every one of them now, so nothing is left to come due later.
     */
    @BeforeEach
    void drainWhatOtherTestsLeftBehind() {
        Instant farAhead = Instant.now().plus(Duration.ofDays(2));
        while (relay.runOnce(farAhead) > 0) {
            // The default gateway answers Delivered, so each leftover row is delivered and marked done.
            // A row that cannot be delivered is rescheduled beyond farAhead, so the loop always ends.
        }
    }

    private Refund refundOf(Payment payment, long paise) {
        selector.use(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a-ref"))
                .refundingWith(new RefundOutcome.Refunded("refund-ref")));
        return refundService
                .create(new RefundCommand("rk-" + UUID.randomUUID(), payment.id(), merchant, Money.ofPaise(paise)))
                .refund();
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
    void deliversTheCaptureEventOnceAndMarksItDone() {
        Payment payment = pay();

        relay.runOnce();
        relay.runOnce();

        assertThat(ledger.receivedFor(payment.id())).singleElement().satisfies(event -> {
            assertThat(event.eventId()).isEqualTo(PaymentCaptured.eventIdFor(payment.id()));
            assertThat(event.merchantId()).isEqualTo(merchant);
            assertThat(event.provider()).isEqualTo("alpha");
            assertThat(event.grossPaise()).isEqualTo(49_900);
            assertThat(event.feePaise()).isEqualTo(998);
            assertThat(event.occurredAt()).isEqualTo(payment.updatedAt());
        });
        assertThat(outboxRow(payment.id())).containsEntry("status", "DONE");
    }

    @Test
    void retriesWithBackoffWhileTheTransportIsUnavailable() {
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
    void aRejectedCaptureIsDeadLetteredAndNeverRetried() {
        Payment payment = pay();
        ledger.script(payment.id(), new LedgerOutcome.Rejected("RecordTooLargeException"));
        Instant t0 = Instant.now();

        relay.runOnce(t0);
        relay.runOnce(t0.plus(Duration.ofDays(1)));

        assertThat(outboxRow(payment.id()))
                .containsEntry("status", "DEAD")
                .containsEntry("last_error", "RecordTooLargeException");
        assertThat(ledger.receivedFor(payment.id())).hasSize(1);
    }

    @Test
    void theEventIsIdenticalOnEveryRetry() {
        Payment payment = pay();
        ledger.script(payment.id(), new LedgerOutcome.Unavailable("timeout"));
        Instant t0 = Instant.now();

        relay.runOnce(t0);
        relay.runOnce(t0.plus(Duration.ofHours(1)));

        // Same bytes each time: the ledger can safely treat the second as a redelivery.
        List<PaymentCaptured> sent = ledger.receivedFor(payment.id());
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0)).isEqualTo(sent.get(1));
    }

    @Test
    void aBatchStopsCallingTheTransportOnceItReportsAnOutage() {
        List<Payment> mine = List.of(pay(), pay(), pay());
        ledger.setOutage(true);
        int callsBefore = ledger.totalReceived();
        Instant t0 = Instant.now();

        relay.runOnce(t0);

        // One probe found out about the outage; the rest of the batch was not
        // attempted.
        assertThat(ledger.totalReceived() - callsBefore).isEqualTo(1);
        for (Payment payment : mine) {
            assertThat(outboxRow(payment.id())).containsEntry("status", "PENDING");
        }

        ledger.setOutage(false);
        relay.runOnce(t0.plus(Duration.ofHours(1)));

        for (Payment payment : mine) {
            assertThat(outboxRow(payment.id())).containsEntry("status", "DONE");
            assertThat(ledger.receivedFor(payment.id())).isNotEmpty();
        }
    }

    @Test
    void storedAmountsThatDoNotMakeAValidEventAreDeadLetteredAtOnce() {
        Payment payment = pay();
        // A corrupted row: the fee exceeds the payment. No retry can make that a valid
        // capture.
        jdbc.sql("UPDATE ledger_outbox SET fee_paise = 999999999 WHERE payment_id = :id")
                .param("id", payment.id())
                .update();

        relay.runOnce(Instant.now());

        assertThat(outboxRow(payment.id())).containsEntry("status", "DEAD");
        assertThat((String) outboxRow(payment.id()).get("last_error")).contains("invalid capture");
        assertThat(ledger.receivedFor(payment.id())).isEmpty();
    }

    @Test
    void deliversARefundEventOnceItsRefundHasSucceeded() {
        Payment payment = pay();
        Refund refund = refundOf(payment, 10_000);

        relay.runOnce();
        relay.runOnce();

        assertThat(ledger.refundsReceivedFor(payment.id())).singleElement().satisfies(event -> {
            assertThat(event.eventId()).isEqualTo(PaymentRefunded.eventIdFor(refund.id()));
            assertThat(event.refundId()).isEqualTo(refund.id());
            assertThat(event.merchantId()).isEqualTo(merchant);
            assertThat(event.provider()).isEqualTo("alpha");
            assertThat(event.refundPaise()).isEqualTo(10_000);
            assertThat(event.feeRefundPaise()).isEqualTo(200);
            assertThat(event.occurredAt()).isEqualTo(refund.updatedAt());
        });
        assertThat(jdbc.sql("SELECT status FROM ledger_outbox WHERE refund_id = :id").param("id", refund.id())
                .query(String.class).single())
                .isEqualTo("DONE");
    }

    @Test
    void aRefundEventIsIdenticalOnEveryRetry() {
        Payment payment = pay();
        Refund refund = refundOf(payment, 10_000);
        ledger.scriptRefund(refund.id(), new LedgerOutcome.Unavailable("timeout"));
        Instant t0 = Instant.now();

        relay.runOnce(t0);
        relay.runOnce(t0.plus(Duration.ofHours(1)));

        List<PaymentRefunded> sent = ledger.refundsReceivedFor(payment.id());
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0)).isEqualTo(sent.get(1));
    }

    @Test
    void capturesAndRefundsOfOnePaymentAreBothDelivered() {
        Payment payment = pay();
        refundOf(payment, 10_000);

        relay.runOnce();

        assertThat(ledger.receivedFor(payment.id())).hasSize(1);
        assertThat(ledger.refundsReceivedFor(payment.id())).hasSize(1);
    }
}