package com.paymesh.ledger.adapter.in.web;

import com.paymesh.ledger.adapter.in.web.ApiModels.AccountResponse;
import com.paymesh.ledger.adapter.in.web.ApiModels.BalanceResponse;
import com.paymesh.ledger.adapter.in.web.ApiModels.JournalEntryResponse;
import com.paymesh.ledger.adapter.in.web.ApiModels.OpenAccountRequest;
import com.paymesh.ledger.adapter.in.web.ApiModels.PostEntryRequest;
import com.paymesh.ledger.application.LedgerService;
import com.paymesh.ledger.application.PostingResult;
import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Translation only: HTTP in, use case call, HTTP out. No business rules here. */
@RestController
@Tag(name = "Ledger")
class LedgerController {

    private final LedgerService ledger;

    LedgerController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @PostMapping("/accounts")
    @Operation(summary = "Open an account")
    @ApiResponse(responseCode = "201", description = "Account opened")
    @ApiResponse(responseCode = "409", description = "The owner already has an account of this type")
    ResponseEntity<AccountResponse> openAccount(@Valid @RequestBody OpenAccountRequest request) {
        Account account = ledger.openAccount(request.ownerRef(), request.type());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(account.id())
                .toUri();
        return ResponseEntity.created(location).body(AccountResponse.from(account));
    }

    @GetMapping("/accounts")
    @Operation(summary = "Find an account by owner and type")
    @ApiResponse(responseCode = "404", description = "No such account")
    AccountResponse findAccount(@RequestParam String ownerRef, @RequestParam AccountType type) {
        return AccountResponse.from(ledger.findAccount(ownerRef, type));
    }

    @GetMapping("/accounts/{id}")
    @Operation(summary = "Get an account")
    @ApiResponse(responseCode = "404", description = "No such account")
    AccountResponse getAccount(@PathVariable UUID id) {
        return AccountResponse.from(ledger.getAccount(id));
    }

    @GetMapping("/accounts/{id}/balance")
    @Operation(
            summary = "Get an account balance",
            description = "Derived from postings. Pass `at` to read the balance as of a past instant.")
    @ApiResponse(responseCode = "404", description = "No such account")
    BalanceResponse getBalance(
            @PathVariable UUID id,
            @Parameter(description = "ISO-8601 instant, e.g. 2026-12-20T10:15:30Z. Omit for now.")
                    @RequestParam(required = false) Instant at) {
        return BalanceResponse.from(ledger.balance(id, at));
    }

    @PostMapping("/journal-entries")
    @Operation(
            summary = "Post a journal entry",
            description = "Idempotent on `reference`. Debits must equal credits.")
    @ApiResponse(responseCode = "201", description = "Entry recorded")
    @ApiResponse(responseCode = "200", description = "Reference already recorded with the same postings; original returned")
    @ApiResponse(responseCode = "409", description = "Reference already used for a different entry")
    @ApiResponse(responseCode = "422", description = "Entry is unbalanced or references an unknown account")
    ResponseEntity<JournalEntryResponse> postEntry(@Valid @RequestBody PostEntryRequest request) {
        PostingResult result = ledger.post(request.toCommand());
        JournalEntryResponse body = JournalEntryResponse.from(result.entry());
        if (!result.created()) {
            // Replay of a recorded reference: same entry back, nothing new written.
            return ResponseEntity.ok(body);
        }
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{reference}")
                .buildAndExpand(result.entry().reference())
                .toUri();
        return ResponseEntity.created(location).body(body);
    }

    @GetMapping("/journal-entries/{reference}")
    @Operation(summary = "Get a journal entry by reference")
    @ApiResponse(responseCode = "404", description = "No such entry")
    JournalEntryResponse getEntry(@PathVariable String reference) {
        return JournalEntryResponse.from(ledger.getEntry(reference));
    }
}