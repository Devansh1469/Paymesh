
package com.paymesh.payment.application.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.application.CreatePaymentCommand;
import com.paymesh.payment.application.FixedOrderProviderSelector;
import com.paymesh.payment.application.PaymentService;
import com.paymesh.payment.application.PaymentView;
import com.paymesh.payment.application.routing.HealthFilteringSelector;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.PaymentStatus;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RuleCriteria;
import com.paymesh.payment.domain.rules.RuleEffect;
import com.paymesh.payment.domain.rules.RoutingRuleRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

@Import(RuleRoutingFlowTest.RuleRoutedProviders.class)
class RuleRoutingFlowTest extends PostgresTestSupport {

    @TestConfiguration
    static class RuleRoutedProviders {

        @Bean
        @Primary
        ProviderSelector ruleRoutedSelector(RuleSource rules) {
            List<PaymentProvider> providers = List.of(
                    ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a")),
                    ScriptedProvider.returning("bravo", new ChargeOutcome.Approved("b")),
                    ScriptedProvider.returning("charlie", new ChargeOutcome.Approved("c")));

            return new HealthFilteringSelector(
                    new RuleApplyingSelector(
                            new FixedOrderProviderSelector(providers),
                            rules));
        }
    }

    @Autowired
    private PaymentService payments;

    @Autowired
    private RuleService rules;

        @Autowired
    private RoutingRuleRepository ruleRepository;

    @BeforeEach
    void noUnscopedRulesLeftByOtherTests() {
        // The database is shared by every test class and rules are never deleted. A rule with no
        // merchant would apply to these payments too and silently change the routing under test.
        assertThat(ruleRepository.findActive())
                .as("an enabled routing rule without a merchant was left behind by another test")
                .noneMatch(rule -> rule.criteria().merchantId() == null);
    }

    private final String merchant = "m-" + UUID.randomUUID();

    private PaymentView pay(long paise) {
        return payments.create(new CreatePaymentCommand(
                "key-" + UUID.randomUUID(),
                merchant,
                Money.ofPaise(paise),
                PaymentMethod.UPI)).view();
    }

    private String providerFor(long paise) {
        return pay(paise).payment().provider();
    }

    private Rule rule(RuleEffect effect, String provider, RuleCriteria criteria) {
        return rules.create(new CreateRuleCommand(
                "flow test", effect, provider, 0, criteria));
    }

    private RuleCriteria thisMerchant() {
        return new RuleCriteria(merchant, null, null, null);
    }

    @Test
    void withoutRulesTheConfiguredOrderApplies() {
        assertThat(providerFor(10_000)).isEqualTo("alpha");
    }

    @Test
    void aPreferenceRuleChangesWhichProviderHandlesThePaymentImmediately() {
        assertThat(providerFor(10_000)).isEqualTo("alpha");

        rule(RuleEffect.PREFER, "charlie", thisMerchant());

        assertThat(providerFor(10_000)).isEqualTo("charlie");
    }

    @Test
    void anAmountBoundedRuleOnlyAppliesInsideItsRange() {
        rule(RuleEffect.PREFER, "bravo",
                new RuleCriteria(merchant, PaymentMethod.UPI, null, 49_999L));

        assertThat(providerFor(10_000)).isEqualTo("bravo");
        assertThat(providerFor(60_000)).isEqualTo("alpha");
    }

    @Test
    void anExcludeRuleKeepsTheProviderOutOfThePayment() {
        rule(RuleEffect.EXCLUDE, "alpha", thisMerchant());

        assertThat(providerFor(10_000)).isEqualTo("bravo");
    }

    @Test
    void disablingARuleRestoresTheOriginalRouting() {
        Rule rule = rule(RuleEffect.PREFER, "charlie", thisMerchant());

        assertThat(providerFor(10_000)).isEqualTo("charlie");

        rules.setEnabled(rule.id(), false);

        assertThat(providerFor(10_000)).isEqualTo("alpha");
    }

    @Test
    void excludingEveryProviderFailsThePaymentWithoutAnyAttempt() {
        rule(RuleEffect.EXCLUDE, "alpha", thisMerchant());
        rule(RuleEffect.EXCLUDE, "bravo", thisMerchant());
        rule(RuleEffect.EXCLUDE, "charlie", thisMerchant());

        PaymentView view = pay(10_000);

        assertThat(view.payment().status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(view.payment().failureReason()).isEqualTo("no provider available");
        assertThat(view.attempts()).isEmpty();
    }
}
