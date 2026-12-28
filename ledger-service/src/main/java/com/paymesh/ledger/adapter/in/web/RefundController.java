package com.paymesh.ledger.adapter.in.web;

import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.ledger.adapter.in.web.ApiModels.JournalEntryResponse;
import com.paymesh.ledger.application.PostingResult;
import com.paymesh.ledger.application.RefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** HTTP twin of the PaymentRefunded Kafka event: same payload, same use case, same result. */
@RestController
@Tag(name = "Refunds")
class RefundController {

    private final RefundService refunds;

    RefundController(RefundService refunds) {
        this.refunds = refunds;
    }

    @PostMapping("/refunds")
    @Operation(
            summary = "Record a refund",
            description = "Books the refund (merchant and platform fee give back their shares, the provider "
                    + "owes less) as one balanced journal entry. Idempotent on the refund.")
    @ApiResponse(responseCode = "201", description = "Refund booked")
    @ApiResponse(responseCode = "200", description = "Already booked with the same amounts; original returned")
    @ApiResponse(responseCode = "400", description = "Not a valid PaymentRefunded event")
    @ApiResponse(responseCode = "409", description = "The refund was already booked with different amounts")
    ResponseEntity<JournalEntryResponse> record(@RequestBody PaymentRefunded event) {
        PostingResult result = refunds.record(event);
        JournalEntryResponse body = JournalEntryResponse.from(result.entry());
        if (!result.created()) {
            return ResponseEntity.ok(body);
        }
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/journal-entries/{reference}")
                .buildAndExpand(result.entry().reference())
                .toUri();
        return ResponseEntity.created(location).body(body);
    }
}