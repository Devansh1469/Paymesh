package com.paymesh.payment.adapter.in.web;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.paymesh.payment.PostgresTestSupport;
import com.paymesh.payment.ScriptedProvider;
import com.paymesh.payment.StubProviders;
import com.paymesh.payment.SwitchableProviderSelector;
import com.paymesh.payment.domain.provider.ChargeOutcome;
import com.paymesh.payment.domain.provider.RefundOutcome;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Its own merchant and its own provider name per test, so refunds left pending cannot be touched by another test. */
@Import(StubProviders.class)
class RefundApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SwitchableProviderSelector directory;

    private MockMvc mvc;
    private final String merchant = "m-" + UUID.randomUUID();
    private final ScriptedProvider psp = ScriptedProvider.returning(
                    "psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Approved("charge-ref"))
            .refundingWith(new RefundOutcome.Refunded("refund-ref"));

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        directory.use(psp);
    }

    private String paymentId(long paise) throws Exception {
        String response = mvc.perform(post("/payments").header("Idempotency-Key", "pay-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"amountPaise\":%d,\"method\":\"UPI\"}".formatted(merchant, paise)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    private String refundBody(long paise) {
        return "{\"merchantId\":\"%s\",\"amountPaise\":%d}".formatted(merchant, paise);
    }

    private static String key() {
        return "rk-" + UUID.randomUUID();
    }

    @Test
    void createsARefundThatFinishesAtOnce() throws Exception {
        String payment = paymentId(49_900);

        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(10_000)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.provider").value(psp.name()))
                .andExpect(jsonPath("$.amountPaise").value(10_000))
                .andExpect(jsonPath("$.feeRefundPaise").value(200))
                .andExpect(jsonPath("$.pspReference").value("refund-ref"));
    }

    @Test
    void aRefundWhoseProviderIsDownIsAcceptedAsPendingWithAWayToPoll() throws Exception {
        String payment = paymentId(49_900);
        psp.refundingWith(new RefundOutcome.Unavailable("HTTP 503"));

        String response = mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(10_000)))
                .andExpect(status().isAccepted())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.feeRefundPaise").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        mvc.perform(get("/refunds/{id}", (String) JsonPath.read(response, "$.id")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void repeatingTheSameRequestReturnsTheOriginalWith200() throws Exception {
        String payment = paymentId(49_900);
        String key = key();
        String created = mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(10_000)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(10_000)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((String) JsonPath.read(created, "$.id")));
    }

    @Test
    void theSameKeyWithADifferentAmountIsUnprocessable() throws Exception {
        String payment = paymentId(49_900);
        String key = key();
        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(10_000)))
                .andExpect(status().isCreated());

        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(5_000)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void aRefundLargerThanWhatIsLeftIsUnprocessable() throws Exception {
        String payment = paymentId(10_000);

        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(10_001)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Refund not allowed"));
    }

    @Test
    void aProviderRefusalIsAFinishedFailedRefundNotAnError() throws Exception {
        String payment = paymentId(49_900);
        psp.refundingWith(new RefundOutcome.Rejected("EXCEEDS_CHARGE"));

        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(10_000)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value(org.hamcrest.Matchers.containsString("EXCEEDS_CHARGE")));
    }

    @Test
    void anotherMerchantOrAnUnknownPaymentIsNotFound() throws Exception {
        String payment = paymentId(10_000);

        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"someone-else\",\"amountPaise\":100}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/payments/{id}/refunds", UUID.randomUUID()).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(100)))
                .andExpect(status().isNotFound());
    }

    @Test
    void aMissingKeyIsABadRequestAndAMalformedKeyIsUnprocessable() throws Exception {
        String payment = paymentId(10_000);

        mvc.perform(post("/payments/{id}/refunds", payment)
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(100)))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", "not a valid key!")
                        .contentType(MediaType.APPLICATION_JSON).content(refundBody(100)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void anInvalidBodyReturnsFieldErrors() throws Exception {
        String payment = paymentId(10_000);

        mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"merchantId\":\"\",\"amountPaise\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void listsAPaymentsRefundsOldestFirst() throws Exception {
        String payment = paymentId(49_900);
        for (long paise : new long[] {1_000, 2_000}) {
            mvc.perform(post("/payments/{id}/refunds", payment).header("Idempotency-Key", key())
                            .contentType(MediaType.APPLICATION_JSON).content(refundBody(paise)))
                    .andExpect(status().isCreated());
        }

        mvc.perform(get("/payments/{id}/refunds", payment))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].amountPaise").value(1_000))
                .andExpect(jsonPath("$[1].amountPaise").value(2_000));
    }

    @Test
    void unknownRefundsAndPaymentsAreNotFound() throws Exception {
        mvc.perform(get("/refunds/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(get("/payments/{id}/refunds", UUID.randomUUID())).andExpect(status().isNotFound());
    }
}