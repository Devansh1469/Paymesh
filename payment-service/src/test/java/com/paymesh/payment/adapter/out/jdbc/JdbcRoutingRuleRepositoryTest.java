package com.paymesh.payment.adapter.out.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.rules.RoutingRuleRepository;
import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RuleCriteria;
import com.paymesh.payment.domain.rules.RuleEffect;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Rules are never deleted and the database is shared by every test class in the run, so a rule
 * left enabled here would change the routing under test elsewhere. Every rule is therefore scoped
 * to a unique merchant, and the one test that needs an unscoped rule disables it afterwards.
 */
class JdbcRoutingRuleRepositoryTest extends PostgresTestSupport {

    @Autowired
    private RoutingRuleRepository repository;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcClient jdbc;

    private Rule newRule(RuleCriteria criteria) {
        return Rule.create("test", RuleEffect.PREFER, "alpha", 3, criteria, clock);
    }

    private static RuleCriteria ownMerchant() {
        return new RuleCriteria("m-" + UUID.randomUUID(), null, null, null);
    }

    @Test
    void roundTripsARuleWithEveryCriterion() {
        Rule rule = newRule(new RuleCriteria("m-" + UUID.randomUUID(), PaymentMethod.UPI, 100L, 49_999L));

        repository.insert(rule);

        assertThat(repository.findById(rule.id())).contains(rule);
    }

    @Test
    void roundTripsARuleWithNoCriteria() {
        Rule rule = newRule(RuleCriteria.ANY);
        repository.insert(rule);
        try {
            assertThat(repository.findById(rule.id())).contains(rule);
        } finally {
            // An enabled rule with no criteria would apply to every payment in every later test.
            repository.setEnabled(rule.id(), false, clock.instant());
        }
    }

    @Test
    void disabledRulesAreListedButNotActive() {
        Rule rule = newRule(ownMerchant());
        repository.insert(rule);

        assertThat(repository.setEnabled(rule.id(), false, clock.instant())).isTrue();

        assertThat(repository.findAll()).extracting(Rule::id).contains(rule.id());
        assertThat(repository.findActive()).extracting(Rule::id).doesNotContain(rule.id());
        assertThat(repository.findById(rule.id())).get().extracting(Rule::enabled).isEqualTo(false);
    }

    @Test
    void aDisabledRuleCanBeEnabledAgain() {
        Rule rule = newRule(ownMerchant());
        repository.insert(rule);
        repository.setEnabled(rule.id(), false, clock.instant());

        repository.setEnabled(rule.id(), true, clock.instant());

        assertThat(repository.findActive()).extracting(Rule::id).contains(rule.id());
    }

    @Test
    void enablingAnUnknownRuleReportsIt() {
        assertThat(repository.setEnabled(UUID.randomUUID(), true, clock.instant())).isFalse();
    }

    @Test
    void theDatabaseRejectsAnInvertedRangeEvenWithoutTheDomainLayer() {
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO routing_rules (id, name, effect, provider, min_amount_paise, max_amount_paise,
                                                   created_at, updated_at)
                        VALUES (:id, 'bad', 'PREFER', 'alpha', 500, 100, :at, :at)
                        """)
                        .param("id", UUID.randomUUID())
                        .param("at", OffsetDateTime.now())
                        .update())
                .hasStackTraceContaining("routing_rules_range_valid");
    }
}