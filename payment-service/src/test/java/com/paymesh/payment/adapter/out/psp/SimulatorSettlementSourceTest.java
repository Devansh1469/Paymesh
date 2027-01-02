package com.paymesh.payment.adapter.out.psp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.paymesh.payment.domain.reconciliation.SettlementSourceException;
import java.io.IOException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SimulatorSettlementSourceTest {

    private static final Instant FROM = Instant.parse("2026-12-31T00:00:00Z");
    private static final Instant TO = Instant.parse("2027-01-01T00:00:00Z");
    private static final String URL = "http://psp.test/psps/alpha/settlement?from=2026-12-31T00:00:00Z&to=2027-01-01T00:00:00Z";

    // The mock server must be bound before the client is built.
    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://psp.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SimulatorSettlementSource source = new SimulatorSettlementSource(builder.build());

    @Test
    void asksForTheWindowAndReturnsTheFileExactlyAsSent() {
        String file = "#paymesh-settlement,v1,provider=alpha\nrow\nEND,0,0,0\n";
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.GET)).andExpect(header("Accept", "text/csv"))
                .andRespond(withSuccess(file, MediaType.parseMediaType("text/csv")));

        assertThat(source.fetch("alpha", FROM, TO)).isEqualTo(file);
        server.verify();
    }

    @Test
    void anErrorAnswerIsReportedWithItsStatusAndNothingElse() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> source.fetch("alpha", FROM, TO))
                .isInstanceOf(SettlementSourceException.class)
                .hasMessage("the provider's settlement endpoint answered HTTP 404");
    }

    @Test
    void aConnectionFailureRevealsNoAddress() {
        server.expect(requestTo(URL)).andRespond(withException(new IOException("connect to 10.1.2.3:8082 refused")));

        assertThatThrownBy(() -> source.fetch("alpha", FROM, TO))
                .isInstanceOf(SettlementSourceException.class)
                .hasMessage("the provider's settlement endpoint could not be reached")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("10.1.2.3"));
    }

    @Test
    void anEmptyAnswerIsAFailureNotAFile() {
        server.expect(requestTo(URL)).andRespond(withSuccess("", MediaType.parseMediaType("text/csv")));

        assertThatThrownBy(() -> source.fetch("alpha", FROM, TO)).isInstanceOf(SettlementSourceException.class).hasMessageContaining("empty");
    }
}