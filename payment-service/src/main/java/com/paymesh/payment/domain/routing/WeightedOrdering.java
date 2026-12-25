package com.paymesh.payment.domain.routing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.random.RandomGenerator;
import java.util.function.ToDoubleFunction;

/**
 * Orders items by weighted random sampling without replacement (Efraimidis-Spirakis): an item
 * with twice the weight is twice as likely to come first, but nothing is ever excluded.
 * The full order matters because failover walks it.
 */
public final class WeightedOrdering {

    private record Keyed<T>(T item, double key) {}

    private WeightedOrdering() {}

    public static <T> List<T> order(List<T> items, ToDoubleFunction<T> weight, RandomGenerator random) {
        List<Keyed<T>> keyed = new ArrayList<>(items.size());
        for (T item : items) {
            double w = weight.applyAsDouble(item);
            if (!(w > 0)) {
                throw new IllegalArgumentException("weights must be positive, got " + w + " for " + item);
            }
            double u = 1.0 - random.nextDouble(); // in (0, 1], so the log below is always finite
            // The textbook key is u^(1/w). Its logarithm sorts identically and cannot underflow.
            keyed.add(new Keyed<>(item, Math.log(u) / w));
        }
        keyed.sort(Comparator.comparingDouble((Keyed<T> k) -> k.key()).reversed());
        return keyed.stream().map(Keyed::item).toList();
    }
}