package com.paymesh.payment.adapter.out.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.paymesh.payment.domain.reconciliation.LedgerReadException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpLedgerReaderTest {

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://ledger.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpLedgerReader reader = new HttpLedgerReader(builder.build());

    @Test
    void asksForTheReferencesAndReturnsTheTotalsThatExist() {
        server.expect(requestTo("http://ledger.test/entries/summaries")).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.references[0]").value("payment:a"))
                .andRespond(withSuccess("{\"entries\":[{\"reference\":\"payment:a\",\"totalPaise\":49900}]}", MediaType.APPLICATION_JSON));

        assertThat(reader.totals(List.of("payment:a", "payment:b"))).isEqualTo(Map.of("payment:a", 49_900L));
    }

    @Test
    void anEmptyAskNeverCallsTheLedger() {
        assertThat(reader.totals(List.of())).isEmpty();
        server.verify();
    }

    @Test
    void aFailureIsReportedWithoutAnAddress() {
        server.expect(requestTo("http://ledger.test/entries/summaries")).andRespond(withException(new IOException("connect to 10.1.2.3:8081 refused")));

        assertThatThrownBy(() -> reader.totals(List.of("payment:a")))
                .isInstanceOf(LedgerReadException.class).hasMessage("the ledger could not be read");
    }

    @Test
    void aServerErrorAndAnEmptyAnswerAreBothFailuresNotAllClears() {
        server.expect(requestTo("http://ledger.test/entries/summaries")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatThrownBy(() -> reader.totals(List.of("payment:a"))).isInstanceOf(LedgerReadException.class);

        server.reset();
        server.expect(requestTo("http://ledger.test/entries/summaries")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> reader.totals(List.of("payment:a"))).isInstanceOf(LedgerReadException.class);
    }
}