package com.paymesh.payment.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.payment.MutableClock;
import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.PaymentMethod;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RuleEngineTest {

    private static final List<String> OFFERED = List.of("alpha", "bravo", "charlie");

    // Each rule created gets a later timestamp than the one before, so "older" is well defined.
    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final Payment payment = Payment.create("m-1", Money.ofRupees(100), PaymentMethod.UPI, Clock.systemUTC());

    private Rule rule(RuleEffect effect, String provider, int priority, RuleCriteria criteria) {
        Rule rule = Rule.create("rule", effect, provider, priority, criteria, clock);
        clock.advance(Duration.ofSeconds(1));
        return rule;
    }

    private Rule rule(RuleEffect effect, String provider, int priority) {
        return rule(effect, provider, priority, RuleCriteria.ANY);
    }

    private List<String> apply(Payment forPayment, Rule... rules) {
        return RuleEngine.apply(List.of(rules), forPayment, OFFERED, name -> name);
    }

    private List<String> apply(Rule... rules) {
        return apply(payment, rules);
    }

    @Test
    void withoutRulesTheOrderIsUntouched() {
        assertThat(apply()).containsExactly("alpha", "bravo", "charlie");
    }

    @Test
    void preferMovesAProviderToTheFrontAndKeepsTheRestInOrder() {
        assertThat(apply(rule(RuleEffect.PREFER, "charlie", 0))).containsExactly("charlie", "alpha", "bravo");
    }

    @Test
    void excludeRemovesAProvider() {
        assertThat(apply(rule(RuleEffect.EXCLUDE, "bravo", 0))).containsExactly("alpha", "charlie");
    }

    @Test
    void excludeBeatsPreferForTheSameProvider() {
        List<String> result = apply(rule(RuleEffect.PREFER, "bravo", 100), rule(RuleEffect.EXCLUDE, "bravo", 0));

        assertThat(result).containsExactly("alpha", "charlie");
    }

    @Test
    void aHigherPriorityPreferenceComesFirst() {
        List<String> result = apply(rule(RuleEffect.PREFER, "bravo", 1), rule(RuleEffect.PREFER, "charlie", 5));

        assertThat(result).containsExactly("charlie", "bravo", "alpha");
    }

    @Test
    void withEqualPriorityTheOlderRuleWins() {
        List<String> result = apply(rule(RuleEffect.PREFER, "bravo", 0), rule(RuleEffect.PREFER, "charlie", 0));

        assertThat(result).containsExactly("bravo", "charlie", "alpha");
    }

    @Test
    void theOrderRulesAreSuppliedInDoesNotMatter() {
        Rule older = rule(RuleEffect.PREFER, "bravo", 0);
        Rule newer = rule(RuleEffect.PREFER, "charlie", 0);

        assertThat(apply(older, newer)).isEqualTo(apply(newer, older));
    }

    @Test
    void rulesThatDoNotMatchThePaymentAreIgnored() {
        Rule forSomeoneElse = rule(RuleEffect.EXCLUDE, "alpha", 0, new RuleCriteria("m-other", null, null, null));

        assertThat(apply(forSomeoneElse)).containsExactly("alpha", "bravo", "charlie");
    }

    @Test
    void disabledRulesAreIgnored() {
        Instant now = clock.instant();
        Rule off = new Rule(UUID.randomUUID(), "off", RuleEffect.EXCLUDE, "alpha", 0, false, RuleCriteria.ANY, now, now);

        assertThat(apply(off)).containsExactly("alpha", "bravo", "charlie");
    }

    @Test
    void preferringAProviderThatIsNotOfferedChangesNothing() {
        assertThat(apply(rule(RuleEffect.PREFER, "delta", 0))).containsExactly("alpha", "bravo", "charlie");
    }

    @Test
    void excludingEveryProviderLeavesNothing() {
        List<String> result = apply(
                rule(RuleEffect.EXCLUDE, "alpha", 0), rule(RuleEffect.EXCLUDE, "bravo", 0), rule(RuleEffect.EXCLUDE, "charlie", 0));

        assertThat(result).isEmpty();
    }

    @Test
    void upiPaymentsUnderFiveHundredRupeesPreferBravo() {
        Rule rule = rule(RuleEffect.PREFER, "bravo", 0, new RuleCriteria(null, PaymentMethod.UPI, null, 49_999L));
        Payment small = Payment.create("m-1", Money.ofRupees(100), PaymentMethod.UPI, Clock.systemUTC());
        Payment big = Payment.create("m-1", Money.ofRupees(600), PaymentMethod.UPI, Clock.systemUTC());
        Payment card = Payment.create("m-1", Money.ofRupees(100), PaymentMethod.CARD, Clock.systemUTC());

        assertThat(apply(small, rule)).containsExactly("bravo", "alpha", "charlie");
        assertThat(apply(big, rule)).containsExactly("alpha", "bravo", "charlie");
        assertThat(apply(card, rule)).containsExactly("alpha", "bravo", "charlie");
    }
}