package com.paymesh.payment.application.rules;

import com.paymesh.payment.domain.rules.RoutingRuleRepository;
import com.paymesh.payment.domain.rules.Rule;
import com.paymesh.payment.domain.rules.RuleValidationException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class RuleService {

    private final RoutingRuleRepository rules;
    private final KnownProviders knownProviders;
    private final CachedRuleSource cache;
    private final Clock clock;

    public RuleService(
            RoutingRuleRepository rules, KnownProviders knownProviders, CachedRuleSource cache, Clock clock) {
        this.rules = rules;
        this.knownProviders = knownProviders;
        this.cache = cache;
        this.clock = clock;
    }

    public Rule create(CreateRuleCommand command) {
        // A typo would otherwise create a rule that silently does nothing.
        if (!knownProviders.contains(command.provider())) {
            throw new RuleValidationException(
                    "unknown provider '%s'; known providers: %s".formatted(command.provider(), knownProviders));
        }
        Rule rule = Rule.create(
                command.name(), command.effect(), command.provider(), command.priority(), command.criteria(), clock);
        rules.insert(rule);
        cache.invalidate();
        return rule;
    }

    public List<Rule> list() {
        return rules.findAll();
    }

    public Rule setEnabled(UUID id, boolean enabled) {
        if (!rules.setEnabled(id, enabled, clock.instant())) {
            throw new RuleNotFoundException(id);
        }
        cache.invalidate();
        return rules.findById(id).orElseThrow(() -> new RuleNotFoundException(id));
    }
}