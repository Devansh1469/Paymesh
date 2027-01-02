package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.payment.domain.reconciliation.ProviderReversal;
import com.paymesh.payment.domain.reconciliation.ProviderReversalRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcProviderReversalRepository implements ProviderReversalRepository {

    private final JdbcClient jdbc;

    JdbcProviderReversalRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insert(ProviderReversal r) {
        return jdbc.sql("""
                        INSERT INTO provider_reversals (reference, break_id, provider, psp_charge_reference, psp_reference, amount_paise, created_at)
                        VALUES (:reference, :breakId, :provider, :chargeReference, :pspReference, :amount, :createdAt)
                        ON CONFLICT DO NOTHING
                        """)
                .param("reference", r.reference()).param("breakId", r.breakId()).param("provider", r.provider())
                .param("chargeReference", r.pspChargeReference()).param("pspReference", r.pspReference())
                .param("amount", r.amountPaise()).param("createdAt", Timestamps.toDb(r.createdAt()))
                .update() == 1;
    }
}