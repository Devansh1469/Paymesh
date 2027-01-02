package com.paymesh.psp.simulator;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ways for a provider's settlement file to be wrong, switched on by a test or a demo. A real provider's file
 * can omit a charge, report a different amount, list money we never asked for, or arrive cut short.
 */
public record SettlementFaults(
        Set<String> drop, Map<String, Long> amountOverrides, List<Phantom> phantoms, boolean truncate) {

    public static final SettlementFaults NONE = new SettlementFaults(null, null, null, false);

    public SettlementFaults {
        drop = drop == null ? Set.of() : Set.copyOf(drop);
        amountOverrides = amountOverrides == null ? Map.of() : Map.copyOf(amountOverrides);
        phantoms = phantoms == null ? List.of() : List.copyOf(phantoms);
        drop.forEach(SettlementFormat::requireReference);
        amountOverrides.forEach((reference, amount) -> {
            SettlementFormat.requireReference(reference);
            if (amount <= 0) {
                throw new IllegalArgumentException("an overridden amount must be positive: " + reference);
            }
        });
    }

    /** A line for money the provider claims to have moved that we never asked it to. */
    public record Phantom(ProviderEvent.Type type, String merchantReference, String pspReference, long amountPaise) {

        public Phantom {
            SettlementFormat.requireReference(merchantReference);
            type = type == null ? ProviderEvent.Type.CHARGE : type;
            pspReference = pspReference == null ? "phantom_" + merchantReference : pspReference;
            SettlementFormat.requireReference(pspReference);
            if (amountPaise <= 0) {
                throw new IllegalArgumentException("a phantom amount must be positive");
            }
        }
    }
}