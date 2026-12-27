package com.paymesh.payment.domain.rules;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Port for rule storage. There is deliberately no delete: rules are disabled, so history is kept. */
public interface RoutingRuleRepository {

    void insert(Rule rule);

    /** Oldest first. Includes disabled rules. */
    List<Rule> findAll();

    List<Rule> findActive();

    Optional<Rule> findById(UUID id);

    /** @return false if no such rule exists */
    boolean setEnabled(UUID id, boolean enabled, Instant now);
}