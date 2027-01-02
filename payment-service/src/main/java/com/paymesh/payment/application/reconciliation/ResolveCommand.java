package com.paymesh.payment.application.reconciliation;

import com.paymesh.payment.domain.reconciliation.ResolutionAction;

public record ResolveCommand(ResolutionAction action, String note, String resolvedBy) {

    public ResolveCommand {
        if (action == null) {
            throw new ResolutionNotAllowedException("action is required");
        }
        if (resolvedBy == null || resolvedBy.isBlank() || resolvedBy.length() > 64) {
            throw new ResolutionNotAllowedException("resolvedBy is required (1-64 characters): who is taking this action");
        }
        if (note != null && note.length() > 500) {
            throw new ResolutionNotAllowedException("the note can be at most 500 characters");
        }
        // Every decision that closes a break, or moves money, needs a reason that someone can read later.
        if (action != ResolutionAction.REPUBLISH && (note == null || note.isBlank())) {
            throw new ResolutionNotAllowedException("a note saying why is required for " + action);
        }
    }
}