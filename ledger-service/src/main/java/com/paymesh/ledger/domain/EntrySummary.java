package com.paymesh.ledger.domain;

/** @param totalPaise what the entry moves: the sum of its debits, which equals the sum of its credits */
public record EntrySummary(String reference, long totalPaise) {}