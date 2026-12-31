package com.paymesh.payment.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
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
import com.paymesh.payment.StubWebhooks;
import com.paymesh.payment.ScriptedWebhookSender;
import com.paymesh.payment.application.webhook.WebhookDispatcher;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import({StubProviders.class, StubWebhooks.class})
class WebhookApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private SwitchableProviderSelector directory;

    private MockMvc mvc;
    private final String merchant = "m-" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        directory.use(ScriptedProvider.returning(
                "psp-" + UUID.randomUUID().toString().substring(0, 8), new ChargeOutcome.Approved("charge-ref")));
    }

    private String createBody(String url) {
        return "{\"merchantId\":\"%s\",\"url\":\"%s\"}".formatted(merchant, url);
    }

    private String createEndpoint(String url) throws Exception {
        String response = mvc.perform(post("/webhooks/endpoints").contentType(MediaType.APPLICATION_JSON).content(createBody(url)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    @Test
    void registersAnEndpointAndReturnsItsSecret() throws Exception {
        mvc.perform(post("/webhooks/endpoints").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"url\":\"http://127.0.0.1:9/hook\",\"eventTypes\":[\"payment.succeeded\"]}".formatted(merchant)))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.secret").value(containsString("whsec_")))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.eventTypes[0]").value("payment.succeeded"));
    }

    @Test
    void theListNeverContainsASecret() throws Exception {
        createEndpoint("http://127.0.0.1:9/hook");

        String body = mvc.perform(get("/webhooks/endpoints").param("merchantId", merchant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].secret").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(body).doesNotContain("whsec_").doesNotContain("ciphertext");
    }

    @Test
    void anUnacceptableUrlIsUnprocessableWithAReason() throws Exception {
        mvc.perform(post("/webhooks/endpoints").contentType(MediaType.APPLICATION_JSON).content(createBody("ftp://example.com/hook")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("https")));
        mvc.perform(post("/webhooks/endpoints").contentType(MediaType.APPLICATION_JSON).content(createBody("http://user:pw@127.0.0.1/hook")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("credentials")));
    }

    @Test
    void anUnknownEventTypeIsUnprocessable() throws Exception {
        mvc.perform(post("/webhooks/endpoints").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"url\":\"http://127.0.0.1:9/hook\",\"eventTypes\":[\"nope\"]}".formatted(merchant)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void theSameUrlTwiceIsAConflict() throws Exception {
        createEndpoint("http://127.0.0.1:9/hook");

        mvc.perform(post("/webhooks/endpoints").contentType(MediaType.APPLICATION_JSON).content(createBody("http://127.0.0.1:9/hook")))
                .andExpect(status().isConflict());
    }

    @Test
    void aMissingFieldReturnsFieldErrors() throws Exception {
        mvc.perform(post("/webhooks/endpoints").contentType(MediaType.APPLICATION_JSON).content("{\"merchantId\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void rotatingReturnsANewSecretAndMarksTheEndpointAsRotating() throws Exception {
        String id = createEndpoint("http://127.0.0.1:9/hook");

        mvc.perform(post("/webhooks/endpoints/{id}/rotate-secret", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"overlapMinutes\":60}".formatted(merchant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.secret").value(containsString("whsec_")));

        mvc.perform(get("/webhooks/endpoints").param("merchantId", merchant))
                .andExpect(jsonPath("$[0].rotating").value(true));
    }

    @Test
    void anOverlapOutsideTheRangeIsUnprocessable() throws Exception {
        String id = createEndpoint("http://127.0.0.1:9/hook");

        mvc.perform(post("/webhooks/endpoints/{id}/rotate-secret", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"overlapMinutes\":0}".formatted(merchant)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void disablesAndReenablesAnEndpoint() throws Exception {
        String id = createEndpoint("http://127.0.0.1:9/hook");
        String scope = "{\"merchantId\":\"%s\"}".formatted(merchant);

        mvc.perform(post("/webhooks/endpoints/{id}/disable", id).contentType(MediaType.APPLICATION_JSON).content(scope))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(post("/webhooks/endpoints/{id}/enable", id).contentType(MediaType.APPLICATION_JSON).content(scope))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void anotherMerchantOrAnUnknownEndpointIsNotFound() throws Exception {
        String id = createEndpoint("http://127.0.0.1:9/hook");

        mvc.perform(post("/webhooks/endpoints/{id}/disable", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"someone-else\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/webhooks/endpoints/{id}/rotate-secret", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\"}".formatted(merchant)))
                .andExpect(status().isNotFound());
    }

    @Test
    void aPaymentShowsUpAsAPendingDelivery() throws Exception {
        createEndpoint("http://127.0.0.1:9/hook");
        mvc.perform(post("/payments").header("Idempotency-Key", "pay-" + UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"amountPaise\":1000,\"method\":\"UPI\"}".formatted(merchant)))
                .andExpect(status().isCreated());

        mvc.perform(get("/webhooks/deliveries").param("merchantId", merchant))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].eventType").value("payment.succeeded"))
                .andExpect(jsonPath("$[0].status").value("PENDING"))
                .andExpect(jsonPath("$[0].attempts").value(0));
        mvc.perform(get("/webhooks/deliveries").param("merchantId", merchant).param("status", "DELIVERED"))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void deliveriesOfAnotherMerchantAreNotVisible() throws Exception {
        createEndpoint("http://127.0.0.1:9/hook");
        mvc.perform(post("/payments").header("Idempotency-Key", "pay-" + UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"amountPaise\":1000,\"method\":\"UPI\"}".formatted(merchant)))
                .andExpect(status().isCreated());

        mvc.perform(get("/webhooks/deliveries").param("merchantId", "someone-else"))
                .andExpect(jsonPath("$", hasSize(0)));
    }

        @Autowired
    private WebhookDispatcher dispatcher;

    @Autowired
    private ScriptedWebhookSender sender;

    private String payAndDeliver() throws Exception {
        mvc.perform(post("/payments").header("Idempotency-Key", "pay-" + UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\",\"amountPaise\":1000,\"method\":\"UPI\"}".formatted(merchant)))
                .andExpect(status().isCreated());
        sender.reset();
        dispatcher.runOnce();
        String list = mvc.perform(get("/webhooks/deliveries").param("merchantId", merchant).param("status", "DELIVERED"))
                .andReturn().getResponse().getContentAsString();
        return String.valueOf((Integer) JsonPath.read(list, "$[0].id"));
    }

    @Test
    void replayingADeliveredEventQueuesItAgain() throws Exception {
        createEndpoint("http://127.0.0.1:9/hook");
        String id = payAndDeliver();

        mvc.perform(post("/webhooks/deliveries/{id}/replay", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\"}".formatted(merchant)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.eventType").value("payment.succeeded"));
    }

    @Test
    void replayingTwiceWhileOneIsWaitingIsAConflict() throws Exception {
        createEndpoint("http://127.0.0.1:9/hook");
        String id = payAndDeliver();
        String scope = "{\"merchantId\":\"%s\"}".formatted(merchant);
        mvc.perform(post("/webhooks/deliveries/{id}/replay", id).contentType(MediaType.APPLICATION_JSON).content(scope))
                .andExpect(status().isCreated());

        mvc.perform(post("/webhooks/deliveries/{id}/replay", id).contentType(MediaType.APPLICATION_JSON).content(scope))
                .andExpect(status().isConflict());
    }

    @Test
    void anotherMerchantOrAnUnknownDeliveryIsNotFound() throws Exception {
        createEndpoint("http://127.0.0.1:9/hook");
        String id = payAndDeliver();

        mvc.perform(post("/webhooks/deliveries/{id}/replay", id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"someone-else\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/webhooks/deliveries/{id}/replay", 999_999_999).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"merchantId\":\"%s\"}".formatted(merchant)))
                .andExpect(status().isNotFound());
    }
}