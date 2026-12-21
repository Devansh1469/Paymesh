package com.paymesh.payment.adapter.out.psp;

import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.PaymentProvider;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Adapter from the PaymentProvider port to one PSP on the simulator. A real PSP adapter
 * (Razorpay test mode) follows the same shape: translate the request, then translate
 * every possible failure into a ChargeOutcome.
 */
public final class SimulatorPaymentProvider implements PaymentProvider {

    private record Charge(String reference, long amountPaise) {}

    private record Result(String status, String pspReference, String declineReason) {}

    private final String name;
    private final RestClient client;

    public SimulatorPaymentProvider(String name, RestClient client) {
        this.name = name;
        this.client = client;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public ChargeOutcome charge(ChargeRequest request) {
        try {
            Result result = client.post()
                    .uri("/psps/{psp}/charges", name)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new Charge(request.reference(), request.amount().paise()))
                    .retrieve()
                    .body(Result.class);
            return translate(result);
        } catch (RestClientException e) {
            // Timeouts, refused connections, and any non-2xx all mean "no answer from the PSP".
            return new ChargeOutcome.Unavailable(describe(e));
        }
    }

    private static ChargeOutcome translate(Result result) {
        if (result == null || result.status() == null) {
            return new ChargeOutcome.Unavailable("empty response");
        }
        return switch (result.status()) {
            case "APPROVED" -> new ChargeOutcome.Approved(result.pspReference());
            case "DECLINED" -> new ChargeOutcome.Declined(Objects.requireNonNullElse(result.declineReason(), "UNKNOWN"));
            default -> new ChargeOutcome.Unavailable("unexpected status " + result.status());
        };
    }

    private static String describe(RestClientException e) {
        return e instanceof RestClientResponseException r
                ? "HTTP " + r.getStatusCode().value()
                : "I/O error: " + e.getMessage();
    }
}