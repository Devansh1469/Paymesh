package com.paymesh.ledger.adapter.in.web;

import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.adapter.in.web.ApiModels.AccountResponse;
import com.paymesh.ledger.adapter.in.web.ApiModels.BalanceResponse;
import com.paymesh.ledger.adapter.in.web.ApiModels.JournalEntryResponse;
import com.paymesh.ledger.adapter.in.web.ApiModels.OpenAccountRequest;
import com.paymesh.ledger.adapter.in.web.ApiModels.PostEntryRequest;
import com.paymesh.ledger.application.LedgerService;
import com.paymesh.ledger.application.PostingResult;
import com.paymesh.ledger.domain.Account;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping; //maps an HTTP GET request to a Java method.
import org.springframework.web.bind.annotation.PathVariable; //extracts a value from the URL path.
import org.springframework.web.bind.annotation.PostMapping; //maps an HTTP POST request to a Java method.
import org.springframework.web.bind.annotation.RequestBody; //tells Spring to read the HTTP request body and convert it into a Java object.
import org.springframework.web.bind.annotation.RequestParam; //extracts values from URL query parameters.
import org.springframework.web.bind.annotation.RestController; //marks a class as a REST API controller. Return values from its methods should generally be serialized into the HTTP response body.
import org.springframework.web.servlet.support.ServletUriComponentsBuilder; //It helps construct a URL based on the current HTTP request.

/** Translation only: HTTP in, use case call, HTTP out. No business rules here. */
@RestController
class LedgerController {

    private final LedgerService ledger;

    LedgerController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @PostMapping("/accounts")
    ResponseEntity<AccountResponse> openAccount(@Valid @RequestBody OpenAccountRequest request) {
        Account account = ledger.openAccount(request.ownerRef(), request.type());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(account.id())
                .toUri();
        return ResponseEntity.created(location).body(AccountResponse.from(account));
    }

    @GetMapping("/accounts/{id}")
    AccountResponse getAccount(@PathVariable UUID id) {
        return AccountResponse.from(ledger.getAccount(id));
    }

    /** {@code at} is an ISO-8601 instant, e.g. 2026-12-20T10:15:30Z. Omitted means now. */
    @GetMapping("/accounts/{id}/balance")
    BalanceResponse getBalance(@PathVariable UUID id, @RequestParam(required = false) Instant at) {
        return BalanceResponse.from(ledger.balance(id, at));
    }

    @GetMapping("/accounts")
    AccountResponse findAccount(@RequestParam String ownerRef, @RequestParam AccountType type) {
        return AccountResponse.from(ledger.findAccount(ownerRef, type));
    }

    @PostMapping("/journal-entries")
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
    JournalEntryResponse getEntry(@PathVariable String reference) {
        return JournalEntryResponse.from(ledger.getEntry(reference));
    }
}