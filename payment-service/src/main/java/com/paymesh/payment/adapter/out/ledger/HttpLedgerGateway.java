package com.paymesh.payment.adapter.out.ledger;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentCapturedCodec;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.common.events.PaymentRefundedCodec;
import com.paymesh.payment.domain.ledger.LedgerGateway;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Fallback transport: posts the same event the Kafka path publishes to the ledger's /captures or
 * /refunds endpoint. The body is encoded by the shared codec, so both transports send identical bytes,
 * and the ledger books the event with the same use case either way.
 */
public final class HttpLedgerGateway implements LedgerGateway {

    private final RestClient client;

    public HttpLedgerGateway(RestClient client) {
        this.client = client;
    }

    @Override
    public LedgerOutcome recordCapture(PaymentCaptured event) {
        return post("/captures", PaymentCapturedCodec.encode(event));
    }

    @Override
    public LedgerOutcome recordRefund(PaymentRefunded event) {
        return post("/refunds", PaymentRefundedCodec.encode(event));
    }

    private LedgerOutcome post(String uri, String payload) {
        try {
            // 201 (new) and 200 (already booked) both mean the ledger has it.
            client.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            return new LedgerOutcome.Delivered();
        } catch (HttpClientErrorException e) {
            // A 4xx is the ledger saying no (an invalid event, or one already booked differently).
            return isRetryable(e) ? new LedgerOutcome.Unavailable(describe(e)) : new LedgerOutcome.Rejected(describe(e));
        } catch (RestClientException e) {
            return new LedgerOutcome.Unavailable(describe(e));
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