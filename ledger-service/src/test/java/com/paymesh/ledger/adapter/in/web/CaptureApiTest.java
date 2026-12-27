package com.paymesh.ledger.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.paymesh.ledger.PostgresTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

class CaptureApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;
    private final String merchant = "m-" + UUID.randomUUID();
    private final String provider = "psp-" + UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String eventJson(UUID paymentId, long gross, long fee) {
        return """
                {"eventId":"%s","paymentId":"%s","merchantId":"%s","provider":"%s",
                 "grossPaise":%d,"feePaise":%d,"occurredAt":"2026-01-01T10:00:00Z"}
                """.formatted(UUID.randomUUID(), paymentId, merchant, provider, gross, fee);
    }

    @Test
    void booksACapture() throws Exception {
        mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content(eventJson(UUID.randomUUID(), 49_900, 998)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.postings.length()").value(3));
    }

    @Test
    void repeatingTheSameCaptureReturnsTheOriginal() throws Exception {
        String body = eventJson(UUID.randomUUID(), 49_900, 998);
        String created = mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value((String) JsonPath.read(created, "$.id")));
    }

    @Test
    void theSamePaymentWithDifferentAmountsIsAConflict() throws Exception {
        UUID payment = UUID.randomUUID();
        mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content(eventJson(payment, 49_900, 998)))
                .andExpect(status().isCreated());

        mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content(eventJson(payment, 10_000, 200)))
                .andExpect(status().isConflict());
    }

    @Test
    void aFeeLargerThanTheAmountIsABadRequest() throws Exception {
        mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content(eventJson(UUID.randomUUID(), 100, 500)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aMissingFieldIsABadRequest() throws Exception {
        mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content("{\"grossPaise\":100}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theCapturedAmountShowsUpInTheMerchantBalance() throws Exception {
        mvc.perform(post("/captures").contentType(MediaType.APPLICATION_JSON).content(eventJson(UUID.randomUUID(), 49_900, 998)))
                .andExpect(status().isCreated());
        String account = mvc.perform(get("/accounts").param("ownerRef", merchant).param("type", "MERCHANT"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        mvc.perform(get("/accounts/{id}/balance", (String) JsonPath.read(account, "$.id")))
                .andExpect(jsonPath("$.balancePaise").value(48_902));
    }
}