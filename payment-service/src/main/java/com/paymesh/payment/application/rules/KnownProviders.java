package com.paymesh.payment.application.rules;

import java.util.Set;
import java.util.TreeSet;

/** The providers this service routes to. Rules may only refer to these. */
public record KnownProviders(Set<String> names) {

    public KnownProviders {
        names = Set.copyOf(names);
    }

    public boolean contains(String provider) {
        return names.contains(provider);
    }

    @Override
    public String toString() {
        return new TreeSet<>(names).toString();
    }
}