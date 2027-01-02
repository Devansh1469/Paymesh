package com.paymesh.ledger.adapter.in.web;

import com.paymesh.ledger.domain.EntrySummary;
import com.paymesh.ledger.domain.EntrySummaryRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** A read model for reconciliation: what total does each of these entries hold? */
@RestController
@Tag(name = "Reconciliation")
class EntrySummaryController {

    private static final int MAX_REFERENCES = 1_000;
    private static final int MAX_REFERENCE_LENGTH = 200;

    record SummariesRequest(List<String> references) {}

    record SummariesResponse(List<EntrySummary> entries) {}

    private final EntrySummaryRepository summaries;

    EntrySummaryController(EntrySummaryRepository summaries) {
        this.summaries = summaries;
    }

    @PostMapping("/entries/summaries")
    @Operation(summary = "Totals of the entries with these references",
            description = "References without an entry are simply absent from the answer.")
    SummariesResponse summaries(@RequestBody SummariesRequest request) {
        List<String> references = request.references();
        if (references == null || references.isEmpty() || references.size() > MAX_REFERENCES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "send between 1 and " + MAX_REFERENCES + " references");
        }
        if (references.stream().anyMatch(r -> r == null || r.isBlank() || r.length() > MAX_REFERENCE_LENGTH)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "every reference must be 1-" + MAX_REFERENCE_LENGTH + " characters");
        }
        return new SummariesResponse(summaries.findByReferences(references));
    }
}