package com.paymesh.payment.adapter.in.web;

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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(StubProviders.class)
class PaymentApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SwitchableProviderSelector selector;

    private MockMvc mvc;
    private final String merchant = "m-" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        selector.use(ScriptedProvider.returning("alpha", new ChargeOutcome.Approved("a-ref")));
    }

    private String body(long amountPaise) {
        return "{\"merchantId\":\"%s\",\"amountPaise\":%d,\"method\":\"UPI\"}".formatted(merchant, amountPaise);
    }

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }

    @Test
    void createsAPaymentAndReportsItsAttempts() throws Exception {
        mvc.perform(post("/payments").header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.provider").value("alpha"))
                .andExpect(jsonPath("$.attempts[0].outcome").value("APPROVED"));
    }

    @Test
    void showsTheFailoverInTheAttempts() throws Exception {
        selector.use(
                ScriptedProvider.returning("alpha", new ChargeOutcome.Unavailable("HTTP 503")),
                ScriptedProvider.returning("bravo", new ChargeOutcome.Approved("b-ref")));

        mvc.perform(post("/payments").header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.provider").value("bravo"))
                .andExpect(jsonPath("$.attempts[0].outcome").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.attempts[1].outcome").value("APPROVED"));
    }

    @Test
    void replayReturns200AndTheSamePayment() throws Exception {
        String key = newKey();
        String response = mvc.perform(post("/payments").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(response, "$.id");

        mvc.perform(post("/payments").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void sameKeyWithADifferentBodyIsUnprocessable() throws Exception {
        String key = newKey();
        mvc.perform(post("/payments").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andExpect(status().isCreated());

        mvc.perform(post("/payments").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body(100)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void missingIdempotencyKeyIsABadRequest() throws Exception {
        mvc.perform(post("/payments").contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void malformedIdempotencyKeyIsUnprocessable() throws Exception {
        mvc.perform(post("/payments").header("Idempotency-Key", "not a valid key!")
                        .contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void invalidBodyReturnsFieldErrors() throws Exception {
        mvc.perform(post("/payments").header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"\",\"amountPaise\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void getsAPaymentById() throws Exception {
        String response = mvc.perform(post("/payments").header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON).content(body(49_900)))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(response, "$.id");

        mvc.perform(get("/payments/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attempts").isArray());
    }

    @Test
    void unknownPaymentIsNotFound() throws Exception {
        mvc.perform(get("/payments/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }
}