package com.paymesh.payment.domain.reconciliation;

import java.util.List;

/** A settlement file cannot be trusted, so none of it is imported. Mapped to HTTP 422, with the problems listed. */
public class SettlementFormatException extends RuntimeException {

    private final List<String> problems;
    private final int omitted;

    public SettlementFormatException(List<String> problems, int omitted) {
        super("%d problem%s found, so nothing was imported".formatted(
                problems.size() + omitted, problems.size() + omitted == 1 ? "" : "s"));
        this.problems = List.copyOf(problems);
        this.omitted = omitted;
    }

    public static SettlementFormatException of(String problem) {
        return new SettlementFormatException(List.of(problem), 0);
    }

    /** The first few problems, each with its line number where there is one. */
    public List<String> problems() {
        return problems;
    }

    /** How many further problems were found but not listed. */
    public int omitted() {
        return omitted;
    }
}