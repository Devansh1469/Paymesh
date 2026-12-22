package com.paymesh.payment.adapter.out.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.ledger.CaptureEntry;
import com.paymesh.payment.domain.ledger.LedgerOutcome;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpLedgerGatewayTest {

    private static final String BASE = "http://ledger.test";
    private static final UUID CLEARING = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final UUID MERCHANT = UUID.fromString("00000000-0000-0000-0000-0000000000c2");
    private static final UUID FEE = UUID.fromString("00000000-0000-0000-0000-0000000000c3");

    // The mock server must be bound before the client is built.
    private final RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpLedgerGateway gateway = new HttpLedgerGateway(builder.build());

    private final UUID paymentId = UUID.randomUUID();
    private final CaptureEntry capture =
            new CaptureEntry(paymentId, "alpha", "merchant-1", Money.ofPaise(49_900), Money.ofPaise(998));

    private static String accountJson(UUID id, String owner, String type) {
        // Extra fields on purpose: the gateway must tolerate fields it does not use.
        return "{\"id\":\"%s\",\"ownerRef\":\"%s\",\"type\":\"%s\",\"createdAt\":\"2026-01-01T00:00:00Z\"}"
                .formatted(id, owner, type);
    }

    private void expectLookup(String owner, String type, UUID id) {
        server.expect(requestTo(BASE + "/accounts?ownerRef=" + owner + "&type=" + type))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(accountJson(id, owner, type), MediaType.APPLICATION_JSON));
    }

    private void expectAllLookups() {
        expectLookup("alpha", "PSP_CLEARING", CLEARING);
        expectLookup("merchant-1", "MERCHANT", MERCHANT);
        expectLookup("paymesh", "PLATFORM_FEE", FEE);
    }

    @Test
    void recordsACaptureAsBalancedPostings() {
        expectAllLookups();
        server.expect(requestTo(BASE + "/journal-entries"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.reference").value("payment:" + paymentId + ":capture"))
                .andExpect(jsonPath("$.postings.length()").value(3))
                .andExpect(jsonPath("$.postings[0].accountId").value(CLEARING.toString()))
                .andExpect(jsonPath("$.postings[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.postings[0].amountPaise").value(49_900))
                .andExpect(jsonPath("$.postings[1].accountId").value(MERCHANT.toString()))
                .andExpect(jsonPath("$.postings[1].amountPaise").value(48_902))
                .andExpect(jsonPath("$.postings[2].accountId").value(FEE.toString()))
                .andExpect(jsonPath("$.postings[2].amountPaise").value(998))
                .andRespond(withStatus(HttpStatus.CREATED));

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Recorded.class);
        server.verify();
    }

    @Test
    void aReplayOfARecordedEntryCountsAsRecorded() {
        expectAllLookups();
        server.expect(requestTo(BASE + "/journal-entries")).andRespond(withSuccess());

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Recorded.class);
    }

    @Test
    void opensAnAccountThatDoesNotExistYet() {
        server.expect(requestTo(BASE + "/accounts?ownerRef=alpha&type=PSP_CLEARING"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(BASE + "/accounts"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.ownerRef").value("alpha"))
                .andExpect(jsonPath("$.type").value("PSP_CLEARING"))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(accountJson(CLEARING, "alpha", "PSP_CLEARING")));
        expectLookup("merchant-1", "MERCHANT", MERCHANT);
        expectLookup("paymesh", "PLATFORM_FEE", FEE);
        server.expect(requestTo(BASE + "/journal-entries")).andRespond(withStatus(HttpStatus.CREATED));

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Recorded.class);
        server.verify();
    }

    @Test
    void leavesOutTheFeeLegWhenThereIsNoFee() {
        CaptureEntry noFee = new CaptureEntry(paymentId, "alpha", "merchant-1", Money.ofPaise(100), Money.ZERO);
        expectLookup("alpha", "PSP_CLEARING", CLEARING);
        expectLookup("merchant-1", "MERCHANT", MERCHANT);
        server.expect(requestTo(BASE + "/journal-entries"))
                .andExpect(jsonPath("$.postings.length()").value(2))
                .andRespond(withStatus(HttpStatus.CREATED));

        assertThat(gateway.recordCapture(noFee)).isInstanceOf(LedgerOutcome.Recorded.class);
        server.verify();
    }

    @Test
    void remembersAccountIdsAcrossCalls() {
        expectAllLookups();
        server.expect(requestTo(BASE + "/journal-entries")).andRespond(withStatus(HttpStatus.CREATED));
        gateway.recordCapture(capture);
        server.reset();

        // Only the entry is expected now; a repeated account lookup would fail this test.
        server.expect(requestTo(BASE + "/journal-entries")).andRespond(withStatus(HttpStatus.CREATED));

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Recorded.class);
        server.verify();
    }

    @Test
    void aServerErrorIsUnavailable() {
        server.expect(requestTo(BASE + "/accounts?ownerRef=alpha&type=PSP_CLEARING"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }

    @Test
    void tooManyRequestsIsUnavailableBecauseItIsRetryable() {
        server.expect(requestTo(BASE + "/accounts?ownerRef=alpha&type=PSP_CLEARING"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }

    @Test
    void aConflictingEntryIsRejectedForGood() {
        expectAllLookups();
        server.expect(requestTo(BASE + "/journal-entries")).andRespond(withStatus(HttpStatus.CONFLICT));

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Rejected.class);
    }

    @Test
    void aConnectionFailureIsUnavailable() {
        server.expect(requestTo(BASE + "/accounts?ownerRef=alpha&type=PSP_CLEARING"))
                .andRespond(withException(new IOException("connect timed out")));

        assertThat(gateway.recordCapture(capture)).isInstanceOf(LedgerOutcome.Unavailable.class);
    }
}