package com.paymesh.payment.application.routing;

import com.paymesh.payment.domain.Payment;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import com.paymesh.payment.domain.routing.ProviderScorer;
import com.paymesh.payment.domain.routing.ProviderStatsStore;
import com.paymesh.payment.domain.routing.ProviderWindows;
import com.paymesh.payment.domain.routing.WeightedOrdering;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Orders providers by live health: weighted random sampling on each provider's score, so
 * better providers come first more often but no provider is ever excluded. The complete
 * order is the failover order.
 *
 * <p>If the statistics cannot be read, the configured order is returned and the payment goes
 * ahead. Routing is an optimisation, never a dependency.
 */
public final class AdaptiveProviderSelector implements ProviderSelector {

    private static final Logger log = LoggerFactory.getLogger(AdaptiveProviderSelector.class);

    private final List<PaymentProvider> providers;
    private final List<String> names;
    private final ProviderStatsStore stats;
    private final ProviderScorer scorer;
    private final RandomGenerator random;
    private final CooldownGate gate;

    public AdaptiveProviderSelector(
            List<PaymentProvider> providers,
            ProviderStatsStore stats,
            ProviderScorer scorer,
            RandomGenerator random,
            CooldownGate gate) {
        this.providers = List.copyOf(providers);
        this.names = this.providers.stream().map(PaymentProvider::name).toList();
        this.stats = stats;
        this.scorer = scorer;
        this.random = random;
        this.gate = gate;
    }

    @Override
    public List<PaymentProvider> candidates(Payment payment) {
        Map<String, ProviderWindows> windows = readWindows();
        if (windows == null) {
            return providers;
        }
        Map<String, Double> scores = new HashMap<>();
        for (String name : names) {
            scores.put(name, scorer.score(windows.getOrDefault(name, ProviderWindows.EMPTY)));
        }
        log.debug("provider scores: {}", scores);
        return WeightedOrdering.order(providers, provider -> scores.get(provider.name()), random);
    }

    /** Null means "no statistics available": the caller falls back to the configured order. */
    private Map<String, ProviderWindows> readWindows() {
        if (!gate.allowed()) {
            return null;
        }
        try {
            Map<String, ProviderWindows> windows = stats.read(names);
            gate.recordSuccess();
            return windows;
        } catch (RuntimeException e) {
            gate.recordFailure();
            log.warn("routing statistics unavailable, using the configured provider order: {}", e.toString());
            return null;
        }
    }
}