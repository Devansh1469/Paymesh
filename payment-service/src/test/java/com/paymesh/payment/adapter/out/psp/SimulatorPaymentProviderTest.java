package com.paymesh.payment.adapter.out.psp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.paymesh.common.money.Money;
import com.paymesh.payment.domain.PaymentMethod;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.ChargeRequest;
import com.paymesh.payment.domain.provider.RefundOutcome;
import com.paymesh.payment.domain.provider.RefundRequest;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SimulatorPaymentProviderTest {

    // Field order matters: the mock server must be bound before the client is built.
    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://psp.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SimulatorPaymentProvider provider = new SimulatorPaymentProvider("alpha", builder.build());

    private final ChargeRequest request =
            new ChargeRequest("ref-1", UUID.randomUUID(), Money.ofRupees(499), PaymentMethod.UPI);

    @Test
    void mapsAnApprovalAndSendsTheAttemptReference() {
        server.expect(requestTo("http://psp.test/psps/alpha/charges"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.reference").value("ref-1"))
                .andExpect(jsonPath("$.amountPaise").value(49_900))
                .andRespond(withSuccess("{\"status\":\"APPROVED\",\"pspReference\":\"sim_1\"}", MediaType.APPLICATION_JSON));

        assertThat(provider.charge(request)).isEqualTo(new ChargeOutcome.Approved("sim_1"));
    }

    @Test
    void mapsADecline() {
        server.expect(requestTo("http://psp.test/psps/alpha/charges"))
                .andRespond(withSuccess(
                        "{\"status\":\"DECLINED\",\"pspReference\":\"sim_1\",\"declineReason\":\"ISSUER_DECLINED\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(provider.charge(request)).isEqualTo(new ChargeOutcome.Declined("ISSUER_DECLINED"));
    }

    @Test
    void aServerErrorIsUnavailable() {
        server.expect(requestTo("http://psp.test/psps/alpha/charges"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(provider.charge(request)).isInstanceOf(ChargeOutcome.Unavailable.class);
    }

    @Test
    void aConnectionFailureIsUnavailable() {
        server.expect(requestTo("http://psp.test/psps/alpha/charges"))
                .andRespond(withException(new IOException("connect timed out")));

        assertThat(provider.charge(request)).isInstanceOf(ChargeOutcome.Unavailable.class);
    }

    @Test
    void anUnknownStatusIsUnavailableNotApproved() {
        server.expect(requestTo("http://psp.test/psps/alpha/charges"))
                .andRespond(withSuccess("{\"status\":\"PENDING\"}", MediaType.APPLICATION_JSON));

        assertThat(provider.charge(request)).isInstanceOf(ChargeOutcome.Unavailable.class);
    }

    private final RefundRequest refundRequest =
            new RefundRequest("refund-1", UUID.randomUUID(), "sim_charge_1", Money.ofPaise(4_000));

    @Test
    void mapsARefundAndSendsTheChargeReference() {
        server.expect(requestTo("http://psp.test/psps/alpha/refunds"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.reference").value("refund-1"))
                .andExpect(jsonPath("$.chargeReference").value("sim_charge_1"))
                .andExpect(jsonPath("$.amountPaise").value(4_000))
                .andRespond(withSuccess("{\"status\":\"REFUNDED\",\"pspReference\":\"simref_1\"}", MediaType.APPLICATION_JSON));

        assertThat(provider.refund(refundRequest)).isEqualTo(new RefundOutcome.Refunded("simref_1"));
    }

    @Test
    void mapsARefusedRefundToARejection() {
        server.expect(requestTo("http://psp.test/psps/alpha/refunds"))
                .andRespond(withSuccess(
                        "{\"status\":\"REJECTED\",\"pspReference\":\"simref_1\",\"rejectReason\":\"EXCEEDS_CHARGE\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(provider.refund(refundRequest)).isEqualTo(new RefundOutcome.Rejected("EXCEEDS_CHARGE"));
    }

    @Test
    void aServerErrorOnARefundIsUnavailable() {
        server.expect(requestTo("http://psp.test/psps/alpha/refunds"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(provider.refund(refundRequest)).isInstanceOf(RefundOutcome.Unavailable.class);
    }

    @Test
    void aConnectionFailureOnARefundIsUnavailable() {
        server.expect(requestTo("http://psp.test/psps/alpha/refunds"))
                .andRespond(withException(new IOException("connect timed out")));

        assertThat(provider.refund(refundRequest)).isInstanceOf(RefundOutcome.Unavailable.class);
    }

    @Test
    void anUnknownRefundStatusIsUnavailableNotARefusal() {
        server.expect(requestTo("http://psp.test/psps/alpha/refunds"))
                .andRespond(withSuccess("{\"status\":\"PENDING\"}", MediaType.APPLICATION_JSON));

        assertThat(provider.refund(refundRequest)).isInstanceOf(RefundOutcome.Unavailable.class);
    }
}