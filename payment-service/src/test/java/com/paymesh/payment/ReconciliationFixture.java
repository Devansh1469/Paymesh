package com.paymesh.payment;

import static com.paymesh.payment.SettlementFiles.charge;
import static com.paymesh.payment.SettlementFiles.file;

import com.paymesh.common.money.Money;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.PaymentService;
import com.paymesh.payment.application.reconciliation.BreakService;
import com.paymesh.payment.application.reconciliation.ReconciliationService;
import com.paymesh.payment.application.reconciliation.SettlementImportService;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.reconciliation.BreakStatus;
import com.paymesh.payment.domain.reconciliation.ReconciliationBreak;
import com.paymesh.payment.domain.reconciliation.ReconciliationRun;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** A world with its own providers, so nothing another test left in the shared database can be in play. */
public abstract class ReconciliationFixture extends PostgresTestSupport {

    @Autowired
    protected PaymentService payments;

    @Autowired
    protected SettlementImportService imports;

    @Autowired
    protected ReconciliationService reconciliation;

    @Autowired
    protected BreakService breaks;

    @Autowired
    protected SwitchableProviderSelector directory;

    @Autowired
    protected ScriptedLedgerReader ledgerReader;

    protected final Instant from = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
    protected final Instant to = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
    protected final String merchant = "m-" + UUID.randomUUID();

    @BeforeEach
    void resetLedgerReader() {
        ledgerReader.reset();
    }

    protected static String providerName() {
        return "psp-" + UUID.randomUUID().toString().substring(0, 8);
    }

    protected static ScriptedProvider approving(String name) {
        return ScriptedProvider.returning(name, new ChargeOutcome.Approved("ref-" + name))
                .refundingWith(new RefundOutcome.Refunded("refund-ref"));
    }

    /** A provider whose answer to a charge never reaches us (it may well have charged the customer). */
    protected static ScriptedProvider losingResponses(String name) {
        return ScriptedProvider.returning(name, new ChargeOutcome.Unavailable("timed out"))
                .refundingWith(new RefundOutcome.Refunded("refund-ref"));
    }

    protected Payment pay(long paise, ScriptedProvider... providers) {
        directory.use(providers);
        return payments.create(new CreatePaymentCommand("key-" + UUID.randomUUID(), merchant, Money.ofPaise(paise), PaymentMethod.UPI))
                .view().payment();
    }

    protected String chargeLine(String reference, long paise) {
        return charge(reference, "psp-" + reference.replace(':', '-'), paise, Instant.now());
    }

    // /** Imports a provider's file for the fixture's window and returns its id. The provider must be in the directory. */
    protected UUID importFile(String provider, List<String> rows) {
        // The generation time is unique, so two files with the same rows are still different files.
        return imports.importFile(file(provider, from, to, Instant.now().truncatedTo(ChronoUnit.MILLIS).plusNanos(System.nanoTime() % 1_000_000), rows))
                .file().id();
    }

    protected ReconciliationRun run(UUID fileId) {
        return reconciliation.run(fileId, 0);
    }

    protected List<ReconciliationBreak> open(String provider) {
        return breaks.list(BreakStatus.OPEN, provider, null, 200);
    }
}