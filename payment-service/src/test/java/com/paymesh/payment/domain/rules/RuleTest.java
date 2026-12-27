package com.paymesh.payment.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RuleTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void aNewRuleIsEnabledAndTimestamped() {
        Rule rule = Rule.create("prefer bravo", RuleEffect.PREFER, "bravo", 5, RuleCriteria.ANY, CLOCK);

        assertThat(rule.enabled()).isTrue();
        assertThat(rule.createdAt()).isEqualTo(CLOCK.instant()).isEqualTo(rule.updatedAt());
    }

    @Test
    void rejectsABlankName() {
        assertThatThrownBy(() -> Rule.create(" ", RuleEffect.PREFER, "bravo", 0, RuleCriteria.ANY, CLOCK))
                .isInstanceOf(RuleValidationException.class);
    }

    @Test
    void rejectsATooLongName() {
        assertThatThrownBy(() -> Rule.create("x".repeat(101), RuleEffect.PREFER, "bravo", 0, RuleCriteria.ANY, CLOCK))
                .isInstanceOf(RuleValidationException.class);
    }

    @Test
    void rejectsABlankProvider() {
        assertThatThrownBy(() -> Rule.create("r", RuleEffect.EXCLUDE, "", 0, RuleCriteria.ANY, CLOCK))
                .isInstanceOf(RuleValidationException.class);
    }
}