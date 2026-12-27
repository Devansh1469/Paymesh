package com.paymesh.ledger.adapter.in.web;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.ledger.adapter.in.web.ApiModels.JournalEntryResponse;
import com.paymesh.ledger.application.CaptureService;
import com.paymesh.ledger.application.PostingResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** HTTP twin of the PaymentCaptured Kafka event: same payload, same use case, same result. */
@RestController
@Tag(name = "Captures")
class CaptureController {

    private final CaptureService captures;

    CaptureController(CaptureService captures) {
        this.captures = captures;
    }

    @PostMapping("/captures")
    @Operation(
            summary = "Record a captured payment",
            description = "Books the capture (provider clearing, merchant, platform fee) as one balanced "
                    + "journal entry. Idempotent on the payment.")
    @ApiResponse(responseCode = "201", description = "Capture booked")
    @ApiResponse(responseCode = "200", description = "Already booked with the same amounts; original returned")
    @ApiResponse(responseCode = "400", description = "Not a valid PaymentCaptured event")
    @ApiResponse(responseCode = "409", description = "The payment was already booked with different amounts")
    ResponseEntity<JournalEntryResponse> record(@RequestBody PaymentCaptured event) {
        PostingResult result = captures.record(event);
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