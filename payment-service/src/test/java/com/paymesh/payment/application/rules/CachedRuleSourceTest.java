package com.paymesh.payment.application.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.payment.MutableClock;
import com.paymesh.payment.domain.rules.RoutingRuleRepository;
import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RuleCriteria;
import com.paymesh.payment.domain.rules.RuleEffect;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CachedRuleSourceTest {

    private static final class CountingRepository implements RoutingRuleRepository {
        List<Rule> rules = List.of();
        int loads;
        boolean failing;
        Runnable onLoad = () -> {};

        @Override
        public List<Rule> findActive() {
            loads++;
            onLoad.run();
            if (failing) {
                throw new IllegalStateException("database down");
            }
            return rules;
        }

        @Override
        public void insert(Rule rule) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Rule> findAll() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Rule> findById(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean setEnabled(UUID id, boolean enabled, Instant now) {
            throw new UnsupportedOperationException();
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T10:00:00Z"));
    private final CountingRepository repository = new CountingRepository();
    private final CachedRuleSource source = new CachedRuleSource(repository, clock, Duration.ofSeconds(5));

    private Rule rule(String name) {
        return Rule.create(name, RuleEffect.PREFER, "alpha", 0, RuleCriteria.ANY, Clock.systemUTC());
    }

    @Test
    void loadsOnFirstUseThenServesFromMemory() {
        repository.rules = List.of(rule("one"));

        source.activeRules();
        source.activeRules();
        clock.advance(Duration.ofSeconds(4));

        assertThat(source.activeRules()).hasSize(1);
        assertThat(repository.loads).isEqualTo(1);
    }

    @Test
    void picksUpChangesAfterTheRefreshInterval() {
        repository.rules = List.of(rule("one"));
        source.activeRules();

        repository.rules = List.of(rule("one"), rule("two"));
        clock.advance(Duration.ofSeconds(5));

        assertThat(source.activeRules()).hasSize(2);
        assertThat(repository.loads).isEqualTo(2);
    }

    @Test
    void invalidateForcesTheNextCallToReload() {
        repository.rules = List.of(rule("one"));
        source.activeRules();

        repository.rules = List.of();
        source.invalidate();

        assertThat(source.activeRules()).isEmpty();
        assertThat(repository.loads).isEqualTo(2);
    }

    @Test
    void keepsServingTheLastGoodRulesWhenTheDatabaseFails() {
        repository.rules = List.of(rule("one"));
        source.activeRules();

        repository.failing = true;
        clock.advance(Duration.ofSeconds(5));

        assertThat(source.activeRules()).hasSize(1);
        assertThat(source.activeRules()).hasSize(1);
        assertThat(repository.loads).isEqualTo(2); // one failed refresh, then no hammering within the interval
    }

    @Test
    void aFailureOnTheVeryFirstLoadMeansNoRulesUntilTheNextAttempt() {
        repository.failing = true;
        assertThat(source.activeRules()).isEmpty();

        repository.failing = false;
        repository.rules = List.of(rule("one"));
        clock.advance(Duration.ofSeconds(5));

        assertThat(source.activeRules()).hasSize(1);
    }

    @Test
    void aChangeThatLandsDuringAReloadIsNotLost() {
        repository.rules = List.of(rule("old"));
        // The rule change arrives after the reload has started reading, as an API call on another thread would.
        repository.onLoad = () -> {
            repository.onLoad = () -> {};
            source.invalidate();
        };

        source.activeRules(); // returns the possibly stale rules once, but must not keep them
        repository.rules = List.of(rule("new"));

        assertThat(source.activeRules()).extracting(Rule::name).containsExactly("new");
        assertThat(repository.loads).isEqualTo(2);
    }
}