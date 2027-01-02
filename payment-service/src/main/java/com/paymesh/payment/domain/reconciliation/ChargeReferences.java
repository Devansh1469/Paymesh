package com.paymesh.payment.domain.reconciliation;

import java.util.Optional;
import java.util.UUID;

/** The reference we send a provider with a charge, and which it echoes in its settlement file: {@code <paymentId>:<attempt>}. */
public final class ChargeReferences {

    public record Parsed(UUID paymentId, int attempt) {}

    private ChargeReferences() {}

    public static String forAttempt(UUID paymentId, int attempt) {
        return paymentId + ":" + attempt;
    }

    public static Optional<Parsed> parse(String reference) {
        int colon = reference.lastIndexOf(':');
        if (colon < 1) {
            return Optional.empty();
        }
        try {
            int attempt = Integer.parseInt(reference.substring(colon + 1));
            String idText = reference.substring(0, colon);
            UUID id = UUID.fromString(idText);
            // UUID.fromString is lenient about shape; only the canonical form is ours.
            return attempt >= 1 && id.toString().equalsIgnoreCase(idText) ? Optional.of(new Parsed(id, attempt)) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}