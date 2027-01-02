package com.paymesh.payment.domain.reconciliation;

import java.time.Instant;

/** Port for getting a provider's settlement file. A real provider delivers files differently, behind the same port. */
public interface SettlementSource {

    /**
     * @return the file exactly as the provider sent it
     * @throws SettlementSourceException if the provider cannot deliver it right now
     */
    String fetch(String provider, Instant from, Instant to);
}