package com.paymesh.payment.adapter.out.jdbc;

import com.paymesh.common.events.LedgerReferences;
import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.reconciliation.AttemptState;
import com.paymesh.payment.domain.reconciliation.BreakSubject;
import com.paymesh.payment.domain.reconciliation.ChargeReferences;
import com.paymesh.payment.domain.reconciliation.ExpectedLedgerEntry;
import com.paymesh.payment.domain.reconciliation.OurCharge;
import com.paymesh.payment.domain.reconciliation.OurRefund;
import com.paymesh.payment.domain.reconciliation.ReconciliationSources;
import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcReconciliationSources implements ReconciliationSources {

    private static final int CHUNK = 1_000;
    private static final String REVERSAL_PREFIX = "reversal:";

    private record PaymentRow(UUID id, long amountPaise) {}

    private record AttemptRow(UUID paymentId, int number, String outcome, Instant at) {}

    private final JdbcClient jdbc;

    JdbcReconciliationSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, OurCharge> chargesFor(Collection<String> references) {
        Map<String, ChargeReferences.Parsed> parsed = new LinkedHashMap<>();
        for (String reference : references) {
            ChargeReferences.parse(reference).ifPresent(p -> parsed.put(reference, p));
        }
        List<UUID> ids = parsed.values().stream().map(ChargeReferences.Parsed::paymentId).distinct().toList();
        Map<UUID, Long> amounts = new HashMap<>();
        Map<String, AttemptRow> attempts = new HashMap<>();
        for (List<UUID> chunk : chunks(ids)) {
            jdbc.sql("SELECT id, amount_paise FROM payments WHERE id IN (:ids)")
                    .param("ids", chunk)
                    .query((rs, n) -> new PaymentRow(rs.getObject("id", UUID.class), rs.getLong("amount_paise")))
                    .list().forEach(row -> amounts.put(row.id(), row.amountPaise()));
            jdbc.sql("SELECT payment_id, attempt_number, outcome, created_at FROM payment_attempts WHERE payment_id IN (:ids)")
                    .param("ids", chunk)
                    .query((rs, n) -> new AttemptRow(rs.getObject("payment_id", UUID.class), rs.getInt("attempt_number"),
                            rs.getString("outcome"), Timestamps.fromDb(rs, "created_at")))
                    .list().forEach(row -> attempts.put(ChargeReferences.forAttempt(row.paymentId(), row.number()), row));
        }
        Map<String, OurCharge> ours = new HashMap<>();
        parsed.forEach((reference, p) -> {
            Long amount = amounts.get(p.paymentId());
            if (amount == null) {
                return; // no payment behind this reference: the provider charged something we never asked for
            }
            AttemptRow attempt = attempts.get(ChargeReferences.forAttempt(p.paymentId(), p.attempt()));
            ours.put(reference, new OurCharge(reference, p.paymentId(), p.attempt(),
                    attempt == null ? AttemptState.UNRECORDED : state(attempt.outcome()), Money.ofPaise(amount),
                    attempt == null ? null : attempt.at()));
        });
        return ours;
    }

    /** Anything that is not a clear approval or decline counts as "no answer", which is what it was. */
    private static AttemptState state(String outcome) {
        return switch (outcome) {
            case "APPROVED" -> AttemptState.APPROVED;
            case "DECLINED" -> AttemptState.DECLINED;
            default -> AttemptState.UNAVAILABLE;
        };
    }

    @Override
    public Map<String, OurRefund> refundsFor(Collection<String> references) {
        List<UUID> refundIds = new ArrayList<>();
        List<String> reversalReferences = new ArrayList<>();
        for (String reference : references) {
            if (reference.startsWith(REVERSAL_PREFIX)) {
                reversalReferences.add(reference);
            } else {
                parseUuid(reference).ifPresent(refundIds::add);
            }
        }
        Map<String, OurRefund> ours = new HashMap<>();
        for (List<UUID> chunk : chunks(refundIds)) {
            jdbc.sql("SELECT id, status, amount_paise, updated_at FROM refunds WHERE id IN (:ids)")
                    .param("ids", chunk)
                    .query((rs, n) -> new OurRefund(rs.getObject("id", UUID.class).toString(), RefundStatus.valueOf(rs.getString("status")),
                            Money.ofPaise(rs.getLong("amount_paise")), Timestamps.fromDb(rs, "updated_at"), false))
                    .list().forEach(refund -> ours.put(refund.reference(), refund));
        }
        for (List<String> chunk : chunks(reversalReferences)) {
            jdbc.sql("SELECT reference, amount_paise, created_at FROM provider_reversals WHERE reference IN (:refs)")
                    .param("refs", chunk)
                    .query((rs, n) -> new OurRefund(rs.getString("reference"), RefundStatus.SUCCEEDED,
                            Money.ofPaise(rs.getLong("amount_paise")), Timestamps.fromDb(rs, "created_at"), true))
                    .list().forEach(refund -> ours.put(refund.reference(), refund));
        }
        return ours;
    }

    @Override
    public List<OurCharge> approvedAttempts(String provider, Instant from, Instant to) {
        return jdbc.sql("""
                        SELECT a.payment_id, a.attempt_number, a.created_at, p.amount_paise
                          FROM payment_attempts a JOIN payments p ON p.id = a.payment_id
                         WHERE a.provider = :provider AND a.outcome = 'APPROVED'
                           AND a.created_at >= :from AND a.created_at < :to
                        """)
                .param("provider", provider)
                .param("from", Timestamps.toDb(from))
                .param("to", Timestamps.toDb(to))
                .query((rs, n) -> {
                    UUID paymentId = rs.getObject("payment_id", UUID.class);
                    int attempt = rs.getInt("attempt_number");
                    return new OurCharge(ChargeReferences.forAttempt(paymentId, attempt), paymentId, attempt, AttemptState.APPROVED,
                            Money.ofPaise(rs.getLong("amount_paise")), Timestamps.fromDb(rs, "created_at"));
                })
                .list();
    }

    @Override
    public List<OurRefund> succeededRefunds(String provider, Instant from, Instant to) {
        List<OurRefund> refunds = new ArrayList<>(jdbc.sql("""
                        SELECT id, amount_paise, updated_at FROM refunds
                         WHERE provider = :provider AND status = 'SUCCEEDED' AND updated_at >= :from AND updated_at < :to
                        """)
                .param("provider", provider).param("from", Timestamps.toDb(from)).param("to", Timestamps.toDb(to))
                .query((rs, n) -> new OurRefund(rs.getObject("id", UUID.class).toString(), RefundStatus.SUCCEEDED,
                        Money.ofPaise(rs.getLong("amount_paise")), Timestamps.fromDb(rs, "updated_at"), false))
                .list());
        refunds.addAll(jdbc.sql("""
                        SELECT reference, amount_paise, created_at FROM provider_reversals
                         WHERE provider = :provider AND created_at >= :from AND created_at < :to
                        """)
                .param("provider", provider).param("from", Timestamps.toDb(from)).param("to", Timestamps.toDb(to))
                .query((rs, n) -> new OurRefund(rs.getString("reference"), RefundStatus.SUCCEEDED,
                        Money.ofPaise(rs.getLong("amount_paise")), Timestamps.fromDb(rs, "created_at"), true))
                .list());
        return refunds;
    }

    @Override
    public List<ExpectedLedgerEntry> expectedInLedger(String provider, Instant from, Instant to, Instant olderThan) {
        List<ExpectedLedgerEntry> expected = new ArrayList<>(jdbc.sql("""
                        SELECT id, amount_paise FROM payments
                         WHERE provider = :provider AND status = 'SUCCEEDED'
                           AND updated_at >= :from AND updated_at < :to AND updated_at < :olderThan
                        """)
                .param("provider", provider).param("from", Timestamps.toDb(from)).param("to", Timestamps.toDb(to))
                .param("olderThan", Timestamps.toDb(olderThan))
                .query((rs, n) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new ExpectedLedgerEntry(BreakSubject.CHARGE, LedgerReferences.capture(id), id.toString(), id,
                            Money.ofPaise(rs.getLong("amount_paise")));
                })
                .list());
        expected.addAll(jdbc.sql("""
                        SELECT id, amount_paise FROM refunds
                         WHERE provider = :provider AND status = 'SUCCEEDED'
                           AND updated_at >= :from AND updated_at < :to AND updated_at < :olderThan
                        """)
                .param("provider", provider).param("from", Timestamps.toDb(from)).param("to", Timestamps.toDb(to))
                .param("olderThan", Timestamps.toDb(olderThan))
                .query((rs, n) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new ExpectedLedgerEntry(BreakSubject.REFUND, LedgerReferences.refund(id), id.toString(), null,
                            Money.ofPaise(rs.getLong("amount_paise")));
                })
                .list());
        return expected;
    }

    private static Optional<UUID> parseUuid(String text) {
        try {
            UUID id = UUID.fromString(text);
            return id.toString().equalsIgnoreCase(text) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static <T> List<List<T>> chunks(List<T> items) {
        List<List<T>> chunks = new ArrayList<>();
        for (int start = 0; start < items.size(); start += CHUNK) {
            chunks.add(items.subList(start, Math.min(start + CHUNK, items.size())));
        }
        return chunks;
    }
}