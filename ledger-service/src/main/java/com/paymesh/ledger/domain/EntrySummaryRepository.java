package com.paymesh.ledger.domain;

import java.util.Collection;
import java.util.List;

public interface EntrySummaryRepository {

    /** Only references that have an entry are returned. */
    List<EntrySummary> findByReferences(Collection<String> references);
}