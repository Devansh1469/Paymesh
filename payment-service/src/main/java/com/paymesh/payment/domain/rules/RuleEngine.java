package com.paymesh.payment.domain.rules;

import com.paymesh.payment.domain.Payment;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Applies routing rules to an ordered list of providers. Pure logic, so every precedence case
 * can be tested without a database.
 *
 * <ol>
 *   <li>Only enabled rules whose criteria match the payment take part.</li>
 *   <li>Every EXCLUDE removes its provider. EXCLUDE beats PREFER on the same provider.</li>
 *   <li>PREFER rules are ordered by priority (higher first), then by age (older first), and their
 *       providers are moved to the front in that order. Everything else keeps its relative order.</li>
 * </ol>
 */
public final class RuleEngine {

    private static final Comparator<Rule> PRECEDENCE = Comparator.<Rule>comparingInt(Rule::priority)
            .reversed()
            .thenComparing(Rule::createdAt)
            .thenComparing(Rule::id);

    private RuleEngine() {}

    public static <T> List<T> apply(List<Rule> rules, Payment payment, List<T> ordered, Function<T, String> nameOf) {
        List<Rule> matching = rules.stream().filter(rule -> rule.matches(payment)).toList();
        if (matching.isEmpty()) {
            return ordered;
        }

        Set<String> excluded = matching.stream()
                .filter(rule -> rule.effect() == RuleEffect.EXCLUDE)
                .map(Rule::provider)
                .collect(Collectors.toSet());
        List<String> preferred = matching.stream()
                .filter(rule -> rule.effect() == RuleEffect.PREFER)
                .sorted(PRECEDENCE)
                .map(Rule::provider)
                .filter(provider -> !excluded.contains(provider))
                .distinct()
                .toList();
        List<T> remaining = ordered.stream().filter(item -> !excluded.contains(nameOf.apply(item))).toList();

        Map<String, T> byName = new LinkedHashMap<>();
        for (T item : remaining) {
            byName.put(nameOf.apply(item), item);
        }
        List<T> result = new ArrayList<>(remaining.size());
        Set<String> placed = new HashSet<>();
        for (String name : preferred) {
            T item = byName.get(name); // a preferred provider that is not on offer changes nothing
            if (item != null && placed.add(name)) {
                result.add(item);
            }
        }
        for (T item : remaining) {
            if (!placed.contains(nameOf.apply(item))) {
                result.add(item);
            }
        }
        return List.copyOf(result);
    }
}