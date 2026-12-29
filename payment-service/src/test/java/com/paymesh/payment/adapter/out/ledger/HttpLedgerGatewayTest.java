package com.paymesh.payment.adapter.out.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.common.events.PaymentRefunded;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpLedgerGatewayTest {

    private static final String BASE = "http://ledger.test";

    // The mock server must be bound before the client is built.
    private final RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpLedgerGateway gateway = new HttpLedgerGateway(builder.build());

    private final PaymentCaptured event = PaymentCaptured.of(
            UUID.randomUUID(), "merchant-1", "alpha", 49_900, 998, Instant.parse("2026-01-01T10:00:00Z"));

    private LedgerOutcome respondingWith(HttpStatus status) {
        server.expect(requestTo(BASE + "/captures")).andRespond(withStatus(status));
        return gateway.recordCapture(event);
    }

    @Test
    void postsTheEventToTheCapturesEndpoint() {
        server.expect(requestTo(BASE + "/captures"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.paymentId").value(event.paymentId().toString()))
                .andExpect(jsonPath("$.merchantId").value("merchant-1"))
                .andExpect(jsonPath("$.provider").value("alpha"))
                .andExpect(jsonPath("$.grossPaise").value(49_900))
                .andExpect(jsonPath("$.feePaise").value(998))
                .andRespond(withStatus(HttpStatus.CREATED));

        assertThat(gateway.recordCapture(event)).isInstanceOf(LedgerOutcome.Delivered.class);
        server.verify();
    }

    @Test
    void aReplayOfABookedCaptureCountsAsDelivered() {
        assertThat(respondingWith(HttpStatus.OK)).isInstanceOf(LedgerOutcome.Delivered.class);
    }

    @Test
    void aServerErrorIsUnavailable() {
        assertThat(respondingWith(HttpStatus.SERVICE_UNAVAILABLE)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }

    @Test
    void tooManyRequestsAndRequestTimeoutAreUnavailableBecauseTheyAreRetryable() {
        assertThat(respondingWith(HttpStatus.TOO_MANY_REQUESTS)).isInstanceOf(LedgerOutcome.Unavailable.class);
        server.reset();
        assertThat(respondingWith(HttpStatus.REQUEST_TIMEOUT)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }

    @Test
    void aBadRequestIsRejectedForGood() {
        assertThat(respondingWith(HttpStatus.BAD_REQUEST)).isInstanceOf(LedgerOutcome.Rejected.class);
    }

    @Test
    void aCaptureAlreadyBookedDifferentlyIsRejectedForGood() {
        assertThat(respondingWith(HttpStatus.CONFLICT)).isInstanceOf(LedgerOutcome.Rejected.class);
    }

    @Test
    void aConnectionFailureIsUnavailable() {
        server.expect(requestTo(BASE + "/captures")).andRespond(withException(new IOException("connect timed out")));

        assertThat(gateway.recordCapture(event)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }

        private final PaymentRefunded refund = PaymentRefunded.of(
            UUID.randomUUID(), UUID.randomUUID(), "merchant-1", "alpha", 10_000, 200, Instant.parse("2026-01-02T10:00:00Z"));

    private LedgerOutcome refundRespondingWith(HttpStatus status) {
        server.expect(requestTo(BASE + "/refunds")).andRespond(withStatus(status));
        return gateway.recordRefund(refund);
    }

    @Test
    void postsARefundToTheRefundsEndpoint() {
        server.expect(requestTo(BASE + "/refunds"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.refundId").value(refund.refundId().toString()))
                .andExpect(jsonPath("$.paymentId").value(refund.paymentId().toString()))
                .andExpect(jsonPath("$.refundPaise").value(10_000))
                .andExpect(jsonPath("$.feeRefundPaise").value(200))
                .andRespond(withStatus(HttpStatus.CREATED));

        assertThat(gateway.recordRefund(refund)).isInstanceOf(LedgerOutcome.Delivered.class);
        server.verify();
    }

    @Test
    void aRepeatedRefundCountsAsDeliveredAndAConflictIsRejectedForGood() {
        assertThat(refundRespondingWith(HttpStatus.OK)).isInstanceOf(LedgerOutcome.Delivered.class);
        server.reset();
        assertThat(refundRespondingWith(HttpStatus.CONFLICT)).isInstanceOf(LedgerOutcome.Rejected.class);
    }

    @Test
    void aServerErrorOnARefundIsUnavailable() {
        assertThat(refundRespondingWith(HttpStatus.SERVICE_UNAVAILABLE)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }
}