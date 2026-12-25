package com.paymesh.payment.application.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.PaymentService;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentStatus;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import java.util.List;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

/**
 * The real stats store, gate, scorer and selector, with Redis pointed at a port where nothing
 * listens. Payments must go through exactly as if routing were not there.
 */
@Import(FailOpenRoutingTest.DeadRedisRouting.class)
@TestPropertySource(properties = "spring.data.redis.port=1")
class FailOpenRoutingTest extends PostgresTestSupport {

    private static final ScriptedProvider ALPHA =
            ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a-ref"));
    private static final ScriptedProvider BRAVO =
            ScriptedProvider.returning("bravo", new ChargeOutcome.Approved("b-ref"));

    @TestConfiguration
    static class DeadRedisRouting {

        @Bean
        @Primary
        ProviderSelector deadRedisSelector(
                ProviderStatsStore store, ProviderScorer scorer, CooldownGate gate, RandomGenerator random) {
            List<PaymentProvider> providers = List.of(
                    new StatsRecordingProvider(ALPHA, store, gate), new StatsRecordingProvider(BRAVO, store, gate));
            return new AdaptiveProviderSelector(providers, store, scorer, random, gate);
        }
    }

    @Autowired
    private PaymentService payments;

    @Test
    void paymentsSucceedWhileRedisIsDown() {
        int before = ALPHA.calls() + BRAVO.calls();
        String merchant = "m-" + UUID.randomUUID();

        for (int i = 0; i < 5; i++) {
            var result = payments.create(new CreatePaymentCommand(
                    "key-" + UUID.randomUUID(), merchant, Money.ofRupees(499), PaymentMethod.UPI));

            assertThat(result.view().payment().status()).isEqualTo(PaymentStatus.SUCCEEDED);
        }

        // Five payments, one provider call each: routing added no retries and lost no payment.
        assertThat(ALPHA.calls() + BRAVO.calls() - before).isEqualTo(5);
    }
}