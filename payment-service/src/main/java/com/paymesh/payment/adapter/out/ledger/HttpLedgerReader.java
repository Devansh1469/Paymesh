package com.paymesh.payment.adapter.out.ledger;

import com.paymesh.payment.domain.reconciliation.LedgerReadException;
import com.paymesh.payment.domain.reconciliation.LedgerReader;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Asks the ledger for the totals of entries. Failures use a fixed vocabulary: they never carry an address. */
public final class HttpLedgerReader implements LedgerReader {

    private record Entry(String reference, long totalPaise) {}

    private record Response(List<Entry> entries) {}

    private final RestClient client;

    public HttpLedgerReader(RestClient client) {
        this.client = client;
    }

    @Override
    public Map<String, Long> totals(Collection<String> references) {
        if (references.isEmpty()) {
            return Map.of();
        }
        try {
            Response response = client.post()
                    .uri("/entries/summaries")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("references", List.copyOf(references)))
                    .retrieve()
                    .body(Response.class);
            if (response == null || response.entries() == null) {
                throw new LedgerReadException("the ledger gave an empty answer");
            }
            Map<String, Long> totals = new HashMap<>();
            response.entries().forEach(entry -> totals.put(entry.reference(), entry.totalPaise()));
            return totals;
        } catch (RestClientException e) {
            throw new LedgerReadException("the ledger could not be read");
        }
    }
}