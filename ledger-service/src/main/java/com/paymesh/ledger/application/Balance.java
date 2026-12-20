package com.paymesh.ledger.application;

import java.time.Instant;
import java.util.UUID;

public record Balance(UUID accountId, long paise, Instant asOf) {}