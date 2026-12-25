package com.paymesh.payment.domain.routing;

import java.util.Collection;
import java.util.Map;

/**
 * Port to the shared store of provider statistics. Implementations may throw when the store is
 * unreachable; callers treat routing statistics as optional and must not let that fail a payment.
 */
public interface ProviderStatsStore {

    /** @param answered true for an approval or decline, false when the provider was unavailable */
    void record(String provider, boolean answered, long latencyMillis);

    /** One entry per requested provider; a provider with no traffic maps to {@link ProviderWindows#EMPTY}. */
    Map<String, ProviderWindows> read(Collection<String> providers);
}