package com.paymesh.payment.adapter.out.ledger;

import com.paymesh.payment.domain.ledger.CaptureEntry;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Anti-corruption layer between payments and the ledger: this is the only class that knows the
 * ledger's vocabulary (accounts, debits, credits). The payment side speaks in captures and fees.
 */
public final class HttpLedgerGateway implements LedgerGateway {

    /** Owner of the single account that collects platform fees. */
    static final String PLATFORM_OWNER = "paymesh";

    private record AccountKey(String type, String ownerRef) {}

    private record AccountDto(UUID id) {}

    private record OpenAccountDto(String ownerRef, String type) {}

    private record PostingDto(UUID accountId, String direction, long amountPaise) {}

    private record EntryDto(String reference, String description, List<PostingDto> postings) {}

    private final RestClient client;

    // Account ids never change once created, so they are looked up once per process.
    private final Map<AccountKey, UUID> accountIds = new ConcurrentHashMap<>();

    public HttpLedgerGateway(RestClient client) {
        this.client = client;
    }

    @Override
    public LedgerOutcome recordCapture(CaptureEntry entry) {
        try {
            EntryDto dto = toDto(entry);
            // 201 (new) and 200 (replay of the same reference) both mean the ledger has it.
            client.post()
                    .uri("/journal-entries")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(dto)
                    .retrieve()
                    .toBodilessEntity();
            return new LedgerOutcome.Recorded();
        } catch (HttpClientErrorException e) {
            // A 4xx is the ledger saying no (bad entry, or a reference reused with other postings).
            return isRetryable(e) ? new LedgerOutcome.Unavailable(describe(e)) : new LedgerOutcome.Rejected(describe(e));
        } catch (RestClientException e) {
            return new LedgerOutcome.Unavailable(describe(e));
        }
    }

    private EntryDto toDto(CaptureEntry entry) {
        List<PostingDto> postings = new ArrayList<>();
        postings.add(new PostingDto(accountId("PSP_CLEARING", entry.provider()), "DEBIT", entry.gross().paise()));
        // Zero legs are left out: the ledger rejects zero-amount postings.
        if (entry.net().paise() > 0) {
            postings.add(new PostingDto(accountId("MERCHANT", entry.merchantId()), "CREDIT", entry.net().paise()));
        }
        if (entry.fee().paise() > 0) {
            postings.add(new PostingDto(accountId("PLATFORM_FEE", PLATFORM_OWNER), "CREDIT", entry.fee().paise()));
        }
        String description = "Capture of payment %s via %s".formatted(entry.paymentId(), entry.provider());
        return new EntryDto(entry.reference(), description, postings);
    }

    private UUID accountId(String type, String ownerRef) {
        AccountKey key = new AccountKey(type, ownerRef);
        UUID cached = accountIds.get(key);
        if (cached != null) {
            return cached;
        }
        UUID id = lookup(type, ownerRef).orElseGet(() -> open(type, ownerRef));
        accountIds.put(key, id);
        return id;
    }

    private Optional<UUID> lookup(String type, String ownerRef) {
        try {
            AccountDto account = client.get()
                    .uri(uri -> uri.path("/accounts").queryParam("ownerRef", ownerRef).queryParam("type", type).build())
                    .retrieve()
                    .body(AccountDto.class);
            return Optional.ofNullable(account).map(AccountDto::id);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    private UUID open(String type, String ownerRef) {
        try {
            AccountDto account = client.post()
                    .uri("/accounts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new OpenAccountDto(ownerRef, type))
                    .retrieve()
                    .body(AccountDto.class);
            if (account == null) {
                throw new IllegalStateException("ledger returned no body when opening " + type + " account");
            }
            return account.id();
        } catch (HttpClientErrorException.Conflict e) {
            // Another instance opened it between our lookup and our create.
            return lookup(type, ownerRef).orElseThrow(
                    () -> new IllegalStateException(type + " account for '" + ownerRef + "' conflicts but cannot be found"));
        }
    }

    private static boolean isRetryable(HttpClientErrorException e) {
        return e.getStatusCode().isSameCodeAs(HttpStatus.REQUEST_TIMEOUT)
                || e.getStatusCode().isSameCodeAs(HttpStatus.TOO_MANY_REQUESTS);
    }

    private static String describe(RestClientException e) {
        return e instanceof RestClientResponseException r
                ? "HTTP " + r.getStatusCode().value()
                : "I/O error: " + e.getMessage();
    }
}