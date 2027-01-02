package com.paymesh.payment;

import java.time.Instant;
import java.util.List;

/** Builds settlement files in the documented format, with a trailer that always agrees with the rows. */
public final class SettlementFiles {

    public static final Instant FROM = Instant.parse("2026-12-31T00:00:00Z");
    public static final Instant TO = Instant.parse("2027-01-01T00:00:00Z");
    public static final Instant NOON = Instant.parse("2026-12-31T12:00:00Z");

    private SettlementFiles() {}

    public static String charge(String reference, String pspReference, long paise, Instant at) {
        return "CHARGE," + reference + "," + pspReference + "," + paise + "," + at;
    }

    public static String refund(String reference, String pspReference, long paise, Instant at) {
        return "REFUND," + reference + "," + pspReference + "," + paise + "," + at;
    }

    public static String file(String provider, List<String> rows) {
        return file(provider, FROM, TO, NOON, rows);
    }

    public static String file(String provider, Instant from, Instant to, Instant generatedAt, List<String> rows) {
        long charges = 0;
        long refunds = 0;
        StringBuilder out = new StringBuilder();
        out.append("#paymesh-settlement,v1,provider=").append(provider).append(",from=").append(from)
                .append(",to=").append(to).append(",generated=").append(generatedAt).append('\n');
        out.append("record_type,merchant_reference,psp_reference,amount_paise,occurred_at\n");
        for (String row : rows) {
            out.append(row).append('\n');
            String[] fields = row.split(",");
            if (fields[0].equals("CHARGE")) {
                charges += Long.parseLong(fields[3]);
            } else {
                refunds += Long.parseLong(fields[3]);
            }
        }
        out.append("END,").append(rows.size()).append(',').append(charges).append(',').append(refunds).append('\n');
        return out.toString();
    }
}