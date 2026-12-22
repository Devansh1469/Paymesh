package com.paymesh.payment.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.Concurrently;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@Import(StubProviders.class)
class ConcurrentPaymentTest extends PostgresTestSupport {

    private static final int THREADS = 16;

    @Autowired
    private PaymentService payments;

    @Autowired
    private SwitchableProviderSelector selector;

    @Autowired
    private JdbcClient jdbc;

    private final String merchant = "m-" + UUID.randomUUID();

    @Test
    void sameKeyRacedByManyThreadsChargesExactlyOnce() throws Exception {
        // The delay keeps the first request in flight long enough for the others to collide with it.
        ScriptedProvider slow = new ScriptedProvider("alpha", () -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new ChargeOutcome.Approved("a-ref");
        });
        selector.use(slow);
        CreatePaymentCommand command =
                new CreatePaymentCommand("race-" + UUID.randomUUID(), merchant, Money.ofRupees(499), PaymentMethod.UPI);

        List<Object> results = Concurrently.run(THREADS, () -> attempt(command));

        assertThat(results).filteredOn(r -> r instanceof PaymentResult pr && pr.created()).hasSize(1);
        // Everyone else either replays the finished payment or is told the original is still running.
        assertThat(results).allSatisfy(r ->
                assertThat(r).isInstanceOfAny(PaymentResult.class, RequestInProgressException.class));
        assertThat(slow.calls()).isEqualTo(1);
        assertThat(paymentCount()).isEqualTo(1);
    }

    private Object attempt(CreatePaymentCommand command) {
        try {
            return payments.create(command);
        } catch (RequestInProgressException e) {
            return e;
        }
    }

    private long paymentCount() {
        return jdbc.sql("SELECT count(*) FROM payments WHERE merchant_id = :m")
                .param("m", merchant)
                .query(Long.class)
                .single();
    }
}