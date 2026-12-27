package com.paymesh.payment.domain.rules;

import com.paymesh.payment.domain.Payment;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record Rule(
        UUID id,
        String name,
        RuleEffect effect,
        String provider,
        int priority,
        boolean enabled,
        RuleCriteria criteria,
        Instant createdAt,
        Instant updatedAt) {

    private static final int MAX_NAME_LENGTH = 100;
    private static final int MAX_PROVIDER_LENGTH = 32;

    public Rule {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(effect, "effect");
        Objects.requireNonNull(criteria, "criteria");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (name == null || name.isBlank() || name.length() > MAX_NAME_LENGTH) {
            throw new RuleValidationException("name must be 1-" + MAX_NAME_LENGTH + " characters");
        }
        if (provider == null || provider.isBlank() || provider.length() > MAX_PROVIDER_LENGTH) {
            throw new RuleValidationException("provider must be 1-" + MAX_PROVIDER_LENGTH + " characters");
        }
    }

    public static Rule create(
            String name, RuleEffect effect, String provider, int priority, RuleCriteria criteria, Clock clock) {
        Instant now = clock.instant();
        return new Rule(UUID.randomUUID(), name, effect, provider, priority, true, criteria, now, now);
    }

    public boolean matches(Payment payment) {
        return enabled && criteria.condition().matches(payment);
    }
}