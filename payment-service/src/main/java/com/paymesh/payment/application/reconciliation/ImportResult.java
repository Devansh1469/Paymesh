package com.paymesh.payment.application.reconciliation;

import com.paymesh.payment.domain.reconciliation.SettlementFile;

/** {@code created} is false when this exact file had already been imported. */
public record ImportResult(SettlementFile file, boolean created) {}