package com.paymesh.payment.domain.reconciliation;

import com.paymesh.common.money.Money;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads a provider's settlement file, and trusts none of it until all of it has been checked. One bad row
 * rejects the whole file: importing "the good rows" would make half a file look like a complete one. The END
 * trailer must agree with the rows, which is what catches a file that was cut short.
 */
public final class SettlementParser {

    public static final int MAX_CHARACTERS = 5_000_000;
    public static final int MAX_DATA_ROWS = 100_000;

    private static final int MAX_REPORTED_PROBLEMS = 20;
    private static final Duration MAX_WINDOW = Duration.ofDays(31);

    private static final String TAG = "#paymesh-settlement";
    private static final String VERSION = "v1";
    private static final String COLUMNS = "record_type,merchant_reference,psp_reference,amount_paise,occurred_at";

    private static final Pattern PROVIDER = Pattern.compile("[a-z0-9-]{1,32}");
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9:._-]{1,128}");
    private static final Pattern AMOUNT = Pattern.compile("[1-9][0-9]{0,17}");
    private static final Pattern TOTAL = Pattern.compile("0|[1-9][0-9]{0,17}");
    private static final Pattern COUNT = Pattern.compile("0|[1-9][0-9]{0,8}");

    private record Header(String provider, Instant from, Instant to, Instant generatedAt) {}

    /** Collects problems, reporting the first few and counting the rest. */
    private static final class Problems {

        private final List<String> reported = new ArrayList<>();
        private int omitted;

        void add(String problem) {
            if (reported.size() < MAX_REPORTED_PROBLEMS) {
                reported.add(problem);
            } else {
                omitted++;
            }
        }

        void add(int line, String problem) {
            add("line " + line + ": " + problem);
        }

        boolean any() {
            return !reported.isEmpty();
        }

        SettlementFormatException toException() {
            return new SettlementFormatException(reported, omitted);
        }
    }

    /** @throws SettlementFormatException with every problem found (up to a limit), if there is even one */
    public ParsedSettlement parse(String content) {
        if (content == null || content.isBlank()) {
            throw SettlementFormatException.of("the file is empty");
        }
        if (content.length() > MAX_CHARACTERS) {
            throw SettlementFormatException.of("the file is larger than %d characters".formatted(MAX_CHARACTERS));
        }
        List<String> lines = new ArrayList<>(Arrays.asList(content.split("\r?\n", -1)));
        if (lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1); // one trailing newline is normal
        }

        Header header = header(lines);
        Problems problems = new Problems();
        List<SettlementLine> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        long charges = 0;
        long refunds = 0;
        boolean totalsOverflow = false;
        String[] trailer = null;
        int trailerLine = 0;

        for (int index = 2; index < lines.size(); index++) {
            int number = index + 1;
            String text = lines.get(index);
            if (trailer != null) {
                problems.add(number, "content after the END trailer");
                continue;
            }
            if (text.equals("END") || text.startsWith("END,")) {
                trailer = text.split(",", -1);
                trailerLine = number;
                continue;
            }
            if (rows.size() >= MAX_DATA_ROWS) {
                problems.add(number, "more than %d data rows".formatted(MAX_DATA_ROWS));
                break;
            }
            SettlementLine row = row(number, text, header, problems);
            if (row == null) {
                continue;
            }
            if (!seen.add(row.recordType() + "|" + row.merchantReference())) {
                problems.add(number, "duplicate %s for reference %s".formatted(row.recordType(), row.merchantReference()));
                continue;
            }
            rows.add(row);
            try {
                if (row.recordType() == SettlementRecordType.CHARGE) {
                    charges = Math.addExact(charges, row.amount().paise());
                } else {
                    refunds = Math.addExact(refunds, row.amount().paise());
                }
            } catch (ArithmeticException e) {
                totalsOverflow = true;
            }
        }

        if (trailer == null) {
            problems.add("the file is truncated: there is no END trailer");
        } else if (!problems.any()) {
            // With bad rows already reported, the row count and totals mean nothing, so they are not compared.
            checkTrailer(trailer, trailerLine, rows.size(), charges, refunds, problems);
        }
        if (totalsOverflow) {
            problems.add("the totals do not fit in a 64-bit number");
        }
        if (problems.any()) {
            throw problems.toException();
        }
        return new ParsedSettlement(
                header.provider(), header.from(), header.to(), header.generatedAt(), rows,
                Money.ofPaise(charges), Money.ofPaise(refunds));
    }

    private static Header header(List<String> lines) {
        if (lines.size() < 2) {
            throw SettlementFormatException.of("the file has no header");
        }
        String[] meta = lines.get(0).split(",", -1);
        if (meta.length != 6 || !meta[0].equals(TAG)) {
            throw SettlementFormatException.of("line 1: not a Paymesh settlement file (expected "
                    + "#paymesh-settlement,v1,provider=...,from=...,to=...,generated=...)");
        }
        if (!meta[1].equals(VERSION)) {
            throw SettlementFormatException.of("line 1: unsupported version '%s'; this importer reads %s".formatted(meta[1], VERSION));
        }
        List<String> problems = new ArrayList<>();
        String provider = value(meta[2], "provider");
        if (provider == null || !PROVIDER.matcher(provider).matches()) {
            problems.add("line 1: provider must be 1-32 characters of a-z 0-9 -");
        }
        Instant from = instant(value(meta[3], "from"), "from", problems);
        Instant to = instant(value(meta[4], "to"), "to", problems);
        Instant generatedAt = instant(value(meta[5], "generated"), "generated", problems);
        if (from != null && to != null) {
            if (!to.isAfter(from)) {
                problems.add("line 1: the window must end after it starts");
            } else if (Duration.between(from, to).compareTo(MAX_WINDOW) > 0) {
                problems.add("line 1: the window is longer than 31 days");
            }
        }
        if (!lines.get(1).equals(COLUMNS)) {
            problems.add("line 2: the column header must be exactly " + COLUMNS);
        }
        if (!problems.isEmpty()) {
            throw new SettlementFormatException(problems, 0);
        }
        return new Header(provider, from, to, generatedAt);
    }

    private static String value(String part, String key) {
        return part.startsWith(key + "=") ? part.substring(key.length() + 1) : null;
    }

    private static Instant instant(String text, String name, List<String> problems) {
        if (text == null) {
            problems.add("line 1: '%s=' is missing or out of order".formatted(name));
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            problems.add("line 1: %s is not an ISO-8601 instant like 2026-12-31T00:00:00Z".formatted(name));
            return null;
        }
    }

    private static SettlementLine row(int number, String text, Header header, Problems problems) {
        String[] fields = text.split(",", -1);
        if (fields.length != 5) {
            problems.add(number, "expected 5 fields but found " + fields.length);
            return null;
        }
        List<String> local = new ArrayList<>();
        SettlementRecordType type = switch (fields[0]) {
            case "CHARGE" -> SettlementRecordType.CHARGE;
            case "REFUND" -> SettlementRecordType.REFUND;
            default -> null;
        };
        if (type == null) {
            local.add("record_type must be CHARGE or REFUND, not '" + fields[0] + "'");
        }
        if (!REFERENCE.matcher(fields[1]).matches()) {
            local.add("merchant_reference must be 1-128 characters of A-Z a-z 0-9 : . _ -");
        }
        if (!REFERENCE.matcher(fields[2]).matches()) {
            local.add("psp_reference must be 1-128 characters of A-Z a-z 0-9 : . _ -");
        }
        Long amount = null;
        if (AMOUNT.matcher(fields[3]).matches()) {
            amount = Long.parseLong(fields[3]);
        } else {
            local.add("amount_paise must be a positive whole number of paise with no sign, decimals or leading zeros");
        }
        Instant occurredAt = null;
        try {
            occurredAt = Instant.parse(fields[4]);
            if (occurredAt.isBefore(header.from()) || !occurredAt.isBefore(header.to())) {
                local.add("occurred_at is outside the file's own window");
                occurredAt = null;
            }
        } catch (DateTimeParseException e) {
            local.add("occurred_at is not an ISO-8601 instant like 2026-12-31T09:58:12Z");
        }
        if (!local.isEmpty()) {
            local.forEach(problem -> problems.add(number, problem));
            return null;
        }
        return new SettlementLine(type, fields[1], fields[2], Money.ofPaise(amount), occurredAt);
    }

    private static void checkTrailer(String[] trailer, int line, int rows, long charges, long refunds, Problems problems) {
        if (trailer.length != 4
                || !COUNT.matcher(trailer[1]).matches()
                || !TOTAL.matcher(trailer[2]).matches()
                || !TOTAL.matcher(trailer[3]).matches()) {
            problems.add(line, "the END trailer must look like END,<rows>,<charge total>,<refund total>");
            return;
        }
        if (Long.parseLong(trailer[1]) != rows) {
            problems.add(line, "the END trailer says %s rows but the file has %d (it may have been cut short or altered)"
                    .formatted(trailer[1], rows));
        }
        if (Long.parseLong(trailer[2]) != charges) {
            problems.add(line, "the END trailer says charges total %s paise but the rows add up to %d".formatted(trailer[2], charges));
        }
        if (Long.parseLong(trailer[3]) != refunds) {
            problems.add(line, "the END trailer says refunds total %s paise but the rows add up to %d".formatted(trailer[3], refunds));
        }
    }
}