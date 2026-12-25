package com.paymesh.payment.domain.routing;

import java.util.Objects;

/** A provider's recent behaviour (about a minute) and extended behaviour (about five minutes). */
public record ProviderWindows(ProviderStats recent, ProviderStats extended) {

    public static final ProviderWindows EMPTY = new ProviderWindows(ProviderStats.EMPTY, ProviderStats.EMPTY);

    public ProviderWindows {
        Objects.requireNonNull(recent, "recent");
        Objects.requireNonNull(extended, "extended");
    }
}