package com.paymesh.payment.domain.reconciliation;

import com.paymesh.payment.domain.refund.RefundStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compares a provider's settlement file with our records. Pure: everything it needs is passed in.
 *
 * <p>Two directions, with different rules about time. Provider to ours is a lookup by reference, with no window:
 * a charge in the file is found wherever we recorded it. Ours to provider only expects records that fall inside
 * the window, shrunk by {@code margin} at both ends, because our attempt is written after the provider call
 * returns, so events within seconds of a boundary can land in different days.
 */
public final class SettlementMatcher {

    public record Input(
            String provider,
            Instant windowFrom,
            Instant windowTo,
            Duration margin,
            List<SettlementLine> lines,
            Map<String, OurCharge> charges,
            Map<String, OurRefund> refunds,
            List<OurCharge> approvedAttempts,
            List<OurRefund> succeededRefunds) {}

    public List<FoundBreak> match(Input in) {
        List<FoundBreak> found = new ArrayList<>();
        Set<String> listedCharges = new HashSet<>();
        Set<String> listedRefunds = new HashSet<>();
        for (SettlementLine line : in.lines()) {
            if (line.recordType() == SettlementRecordType.CHARGE) {
                listedCharges.add(line.merchantReference());
                charge(in, line, found);
            } else {
                listedRefunds.add(line.merchantReference());
                refund(in, line, found);
            }
        }
        Instant from = in.windowFrom().plus(in.margin());
        Instant to = in.windowTo().minus(in.margin());
        for (OurCharge ours : in.approvedAttempts()) {
            if (within(ours.recordedAt(), from, to) && !listedCharges.contains(ours.reference())) {
                found.add(new FoundBreak(in.provider(), BreakSubject.CHARGE, BreakType.MISSING_AT_PROVIDER, ours.reference(),
                        ours.paymentId(), null, ours.state().name(), ours.paymentAmount().paise(), null,
                        "we recorded an approved charge of %d paise that %s does not list".formatted(ours.paymentAmount().paise(), in.provider())));
            }
        }
        for (OurRefund ours : in.succeededRefunds()) {
            if (within(ours.at(), from, to) && !listedRefunds.contains(ours.reference())) {
                found.add(new FoundBreak(in.provider(), BreakSubject.REFUND, BreakType.MISSING_AT_PROVIDER, ours.reference(),
                        null, null, ours.status().name(), ours.amount().paise(), null,
                        "we recorded a refund of %d paise that %s does not list".formatted(ours.amount().paise(), in.provider())));
            }
        }
        return found;
    }

    private static void charge(Input in, SettlementLine line, List<FoundBreak> found) {
        OurCharge ours = in.charges().get(line.merchantReference());
        long actual = line.amount().paise();
        if (ours == null) {
            found.add(new FoundBreak(in.provider(), BreakSubject.CHARGE, BreakType.UNKNOWN, line.merchantReference(), null,
                    line.pspReference(), null, null, actual,
                    "%s reports a charge of %d paise that we never asked for".formatted(in.provider(), actual)));
        } else if (ours.state() != AttemptState.APPROVED) {
            String recorded = ours.state() == AttemptState.UNRECORDED
                    ? "we have no record of this attempt's outcome"
                    : "we recorded this attempt as " + ours.state();
            found.add(new FoundBreak(in.provider(), BreakSubject.CHARGE, BreakType.UNCONFIRMED, line.merchantReference(),
                    ours.paymentId(), line.pspReference(), ours.state().name(), ours.paymentAmount().paise(), actual,
                    "%s charged %d paise but %s".formatted(in.provider(), actual, recorded)));
        } else if (ours.paymentAmount().paise() != actual) {
            found.add(new FoundBreak(in.provider(), BreakSubject.CHARGE, BreakType.AMOUNT_MISMATCH, line.merchantReference(),
                    ours.paymentId(), line.pspReference(), ours.state().name(), ours.paymentAmount().paise(), actual,
                    "we charged %d paise, %s says %d".formatted(ours.paymentAmount().paise(), in.provider(), actual)));
        }
    }

    private static void refund(Input in, SettlementLine line, List<FoundBreak> found) {
        OurRefund ours = in.refunds().get(line.merchantReference());
        long actual = line.amount().paise();
        if (ours == null) {
            found.add(new FoundBreak(in.provider(), BreakSubject.REFUND, BreakType.UNKNOWN, line.merchantReference(), null,
                    line.pspReference(), null, null, actual,
                    "%s reports a refund of %d paise that we never asked for".formatted(in.provider(), actual)));
        } else if (ours.status() != RefundStatus.SUCCEEDED) {
            found.add(new FoundBreak(in.provider(), BreakSubject.REFUND, BreakType.UNCONFIRMED, line.merchantReference(), null,
                    line.pspReference(), ours.status().name(), ours.amount().paise(), actual,
                    "%s refunded %d paise but we recorded this refund as %s".formatted(in.provider(), actual, ours.status())));
        } else if (ours.amount().paise() != actual) {
            found.add(new FoundBreak(in.provider(), BreakSubject.REFUND, BreakType.AMOUNT_MISMATCH, line.merchantReference(), null,
                    line.pspReference(), ours.status().name(), ours.amount().paise(), actual,
                    "we refunded %d paise, %s says %d".formatted(ours.amount().paise(), in.provider(), actual)));
        }
    }

    private static boolean within(Instant time, Instant from, Instant to) {
        return time != null && !time.isBefore(from) && time.isBefore(to);
    }
}