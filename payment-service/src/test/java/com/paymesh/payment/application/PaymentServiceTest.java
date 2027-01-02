package com.paymesh.payment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.domain.AttemptOutcome;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentAttempt;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentStatus;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.reconciliation.ChargeReferences;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import io.micrometer.core.instrument.MeterRegistry;

/** Each test uses its own merchant, so idempotency keys never collide across tests. */
@Import(StubProviders.class)
class PaymentServiceTest extends PostgresTestSupport {

    @Autowired
    private PaymentService payments;

    @Autowired
    private SwitchableProviderSelector selector;

    @Autowired private MeterRegistry meters;

    private final String merchant = "m-" + UUID.randomUUID();
    private final ScriptedProvider alpha = ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a-ref"));
    private final ScriptedProvider bravo = ScriptedProvider.returning("bravo", new ChargeOutcome.Approved("b-ref"));

    private CreatePaymentCommand command(String key) {
        return new CreatePaymentCommand(key, merchant, Money.ofRupees(499), PaymentMethod.UPI);
    }

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }

    @Test
    void firstProviderApprovesAndTheRestAreNotCalled() {
        selector.use(alpha, bravo);

        PaymentResult result = payments.create(command(newKey()));

        assertThat(result.created()).isTrue();
        assertThat(result.view().payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(result.view().payment().provider()).isEqualTo("alpha");
        assertThat(result.view().attempts()).hasSize(1);
        assertThat(bravo.calls()).isZero();
    }

    @Test
    void failsOverWhenAProviderIsUnavailable() {
        ScriptedProvider down = ScriptedProvider.returning("alpha", new ChargeOutcome.Unavailable("timeout"));
        selector.use(down, bravo);

        PaymentResult result = payments.create(command(newKey()));

        assertThat(result.view().payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(result.view().payment().provider()).isEqualTo("bravo");
        assertThat(result.view().attempts()).extracting(PaymentAttempt::outcome)
                .containsExactly(AttemptOutcome.UNAVAILABLE, AttemptOutcome.APPROVED);
    }

    @Test
    void aDeclineEndsThePaymentWithoutFailover() {
        ScriptedProvider declining = ScriptedProvider.returning("alpha", new ChargeOutcome.Declined("INSUFFICIENT_FUNDS"));
        selector.use(declining, bravo);

        PaymentResult result = payments.create(command(newKey()));

        assertThat(result.view().payment().status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(result.view().payment().failureReason()).contains("INSUFFICIENT_FUNDS");
        assertThat(bravo.calls()).isZero(); // retrying a decline elsewhere could double-charge
    }

    @Test
    void failsWhenEveryProviderIsUnavailable() {
        selector.use(
                ScriptedProvider.returning("alpha", new ChargeOutcome.Unavailable("timeout")),
                ScriptedProvider.returning("bravo", new ChargeOutcome.Unavailable("HTTP 503")));

        PaymentResult result = payments.create(command(newKey()));

        assertThat(result.view().payment().status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(result.view().payment().failureReason()).isEqualTo("no provider available");
        assertThat(result.view().attempts()).hasSize(2);
    }

    @Test
    void aProviderThatThrowsCountsAsUnavailable() {
        ScriptedProvider broken = new ScriptedProvider("alpha", () -> {
            throw new IllegalStateException("bug in adapter");
        });
        selector.use(broken, bravo);

        PaymentResult result = payments.create(command(newKey()));

        assertThat(result.view().payment().provider()).isEqualTo("bravo");
        assertThat(result.view().attempts().get(0).outcome()).isEqualTo(AttemptOutcome.UNAVAILABLE);
    }

    @Test
    void replayReturnsTheOriginalWithoutChargingAgain() {
        selector.use(alpha);
        String key = newKey();
        PaymentResult first = payments.create(command(key));

        PaymentResult replay = payments.create(command(key));

        assertThat(replay.created()).isFalse();
        assertThat(replay.view().payment().id()).isEqualTo(first.view().payment().id());
        assertThat(alpha.calls()).isEqualTo(1);
    }

    @Test
    void reusingAKeyForADifferentRequestIsRejected() {
        selector.use(alpha);
        String key = newKey();
        payments.create(command(key));

        CreatePaymentCommand different = new CreatePaymentCommand(key, merchant, Money.ofRupees(1), PaymentMethod.UPI);

        assertThatThrownBy(() -> payments.create(different)).isInstanceOf(IdempotencyKeyMismatchException.class);
        assertThat(alpha.calls()).isEqualTo(1);
    }

    @Test
    void failsImmediatelyWhenRoutingOffersNoProviderAtAll() {
        selector.use(); // e.g. every circuit is open

        PaymentResult result = payments.create(command(newKey()));

        assertThat(result.view().payment().status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(result.view().payment().failureReason()).isEqualTo("no provider available");
        assertThat(result.view().attempts()).isEmpty();
    }

        private double completed(String status) {
        return meters.counter("paymesh.payments.completed", "status", status).count();
    }

    @Test
    void reportsEachCompletedPaymentByOutcome() {
        selector.use(alpha);
        double succeededBefore = completed("succeeded");
        double failedBefore = completed("failed");

        payments.create(command(newKey()));
        selector.use(ScriptedProvider.returning("alpha", new ChargeOutcome.Declined("NO_FUNDS")));
        payments.create(command(newKey()));

        assertThat(completed("succeeded") - succeededBefore).isEqualTo(1);
        assertThat(completed("failed") - failedBefore).isEqualTo(1);
    }

    @Test
    void sendsTheProviderAReferenceThatReconciliationCanParse() {
        selector.use(alpha);

        Payment payment = payments.create(command(newKey())).view().payment();

        assertThat(alpha.chargeRequests()).singleElement().satisfies(request -> {
            assertThat(request.reference()).isEqualTo(ChargeReferences.forAttempt(payment.id(), 1));
            assertThat(ChargeReferences.parse(request.reference())).isPresent();
        });
    }
}