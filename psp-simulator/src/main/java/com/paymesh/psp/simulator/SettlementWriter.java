package com.paymesh.psp.simulator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Renders a provider's settlement file. Pure, so the exact bytes are easy to pin down in a test. */
final class SettlementWriter {

    private SettlementWriter() {}

    /** The window is half-open: an event at exactly {@code from} is in, one at exactly {@code to} is out. */
    static String write(
            String psp, Instant from, Instant to, Instant generatedAt, List<ProviderEvent> events, SettlementFaults faults) {
        List<ProviderEvent> rows = new ArrayList<>();
        for (ProviderEvent event : events) {
            if (event.occurredAt().isBefore(from) || !event.occurredAt().isBefore(to)) {
                continue;
            }
            if (faults.drop().contains(event.merchantReference())) {
                continue;
            }
            Long override = faults.amountOverrides().get(event.merchantReference());
            rows.add(override == null
                    ? event
                    : new ProviderEvent(event.type(), event.merchantReference(), event.pspReference(), override, event.occurredAt()));
        }
        for (SettlementFaults.Phantom phantom : faults.phantoms()) {
            rows.add(new ProviderEvent(phantom.type(), phantom.merchantReference(), phantom.pspReference(), phantom.amountPaise(), from));
        }
        rows.sort(Comparator.comparing(ProviderEvent::occurredAt)
                .thenComparing(ProviderEvent::type)
                .thenComparing(ProviderEvent::merchantReference));
        if (faults.truncate() && !rows.isEmpty()) {
            rows.remove(rows.size() - 1); // the file stops short, and (below) without its trailer
        }

        StringBuilder out = new StringBuilder();
        out.append("#paymesh-settlement,v1,provider=").append(psp)
                .append(",from=").append(from)
                .append(",to=").append(to)
                .append(",generated=").append(generatedAt).append('\n');
        out.append(SettlementFormat.COLUMNS).append('\n');
        long charges = 0;
        long refunds = 0;
        for (ProviderEvent row : rows) {
            out.append(row.type()).append(',')
                    .append(row.merchantReference()).append(',')
                    .append(row.pspReference()).append(',')
                    .append(row.amountPaise()).append(',')
                    .append(row.occurredAt()).append('\n');
            if (row.type() == ProviderEvent.Type.CHARGE) {
                charges += row.amountPaise();
            } else {
                refunds += row.amountPaise();
            }
        }
        if (!faults.truncate()) {
            out.append("END,").append(rows.size()).append(',').append(charges).append(',').append(refunds).append('\n');
        }
        return out.toString();
    }
}