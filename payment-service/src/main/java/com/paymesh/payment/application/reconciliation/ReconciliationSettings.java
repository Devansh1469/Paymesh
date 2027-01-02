package com.paymesh.payment.application.reconciliation;

import java.time.Duration;

/** @param ledgerSettleMargin how old a success must be before the ledger is expected to hold it */
public record ReconciliationSettings(Duration windowMargin, Duration ledgerSettleMargin) {}