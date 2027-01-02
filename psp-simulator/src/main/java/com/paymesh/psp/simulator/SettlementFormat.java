package com.paymesh.psp.simulator;

import java.util.regex.Pattern;

/** The parts of the settlement file format the simulator has to get exactly right. */
final class SettlementFormat {

    static final String COLUMNS = "record_type,merchant_reference,psp_reference,amount_paise,occurred_at";

    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9:._-]{1,128}");

    private SettlementFormat() {}

    /** References go into the file unquoted, so anything that is not plain is refused where it enters. */
    static void requireReference(String value) {
        if (value == null || !REFERENCE.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "a reference may only use A-Z a-z 0-9 : . _ - and be 1-128 characters long: " + value);
        }
    }
}   