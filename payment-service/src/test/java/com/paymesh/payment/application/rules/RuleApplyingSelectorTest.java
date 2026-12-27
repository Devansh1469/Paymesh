package com.paymesh.payment.application.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.application.routing.HealthFilteringSelector;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RuleCriteria;
import com.paymesh.payment.domain.rules.RuleEffect;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleApplyingSelectorTest {

    private static PaymentProvider provider(String name, boolean available) {
        return new PaymentProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public ChargeOutcome charge(ChargeRequest request) {
                return new ChargeOutcome.Approved("ref");
            }

            @Override
            public boolean isAvailable() {
                return available;
            }
        };
    }

    private final PaymentProvider alpha = provider("alpha", true);
    private final PaymentProvider bravo = provider("bravo", true);
    private final PaymentProvider charlie = provider("charlie", true);
    private final ProviderSelector base = payment -> List.of(alpha, bravo, charlie);
    private final Payment payment = Payment.create("m-1", Money.ofRupees(100), PaymentMethod.UPI, Clock.systemUTC());

    private static Rule rule(RuleEffect effect, String provider) {
        return Rule.create("rule", effect, provider, 0, RuleCriteria.ANY, Clock.systemUTC());
    }

    @Test
    void appliesTheActiveRulesToTheDelegatesOrder() {
        RuleApplyingSelector selector =
                new RuleApplyingSelector(base, () -> List.of(rule(RuleEffect.PREFER, "charlie")));

        assertThat(selector.candidates(payment)).containsExactly(charlie, alpha, bravo);
    }

    @Test
    void fallsBackToTheDelegatesOrderWhenRulesCannotBeRead() {
        RuleApplyingSelector selector = new RuleApplyingSelector(base, () -> {
            throw new IllegalStateException("rule source broken");
        });

        assertThat(selector.candidates(payment)).containsExactly(alpha, bravo, charlie);
    }

    @Test
    void aPreferredProviderWithAnOpenCircuitIsStillSkippedBecauseHealthRunsLast() {
        PaymentProvider brokenCharlie = provider("charlie", false);
        ProviderSelector offered = p -> List.of(alpha, bravo, brokenCharlie);
        ProviderSelector chain = new HealthFilteringSelector(
                new RuleApplyingSelector(offered, () -> List.of(rule(RuleEffect.PREFER, "charlie"))));

        assertThat(chain.candidates(payment)).containsExactly(alpha, bravo);
    }
}