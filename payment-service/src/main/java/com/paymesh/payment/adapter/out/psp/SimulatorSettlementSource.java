package com.paymesh.payment.adapter.out.psp;

import com.paymesh.payment.domain.reconciliation.SettlementSource;
import com.paymesh.payment.domain.reconciliation.SettlementSourceException;
import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Fetches a settlement file from the simulator. A real provider (SFTP drop, report API) is another adapter behind
 * the same port. Failures are reported from a fixed vocabulary: the message reaches an API caller, and an exception
 * message could name an internal address.
 */
public final class SimulatorSettlementSource implements SettlementSource {

    private final RestClient client;

    public SimulatorSettlementSource(RestClient client) {
        this.client = client;
    }

    @Override
    public String fetch(String provider, Instant from, Instant to) {
        try {
            String body = client.get()
                    .uri(uri -> uri.path("/psps/{psp}/settlement")
                            .queryParam("from", from.toString())
                            .queryParam("to", to.toString())
                            .build(provider))
                    .accept(MediaType.parseMediaType("text/csv"))
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                throw new SettlementSourceException("the provider returned an empty settlement file");
            }
            return body;
        } catch (RestClientResponseException e) {
            throw new SettlementSourceException("the provider's settlement endpoint answered HTTP " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new SettlementSourceException("the provider's settlement endpoint could not be reached");
        }
    }
}