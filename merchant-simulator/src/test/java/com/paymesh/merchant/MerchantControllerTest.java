package com.paymesh.merchant;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class MerchantControllerTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");
    private static final String SECRET = "whsec_test";

    private final MerchantState state = new MerchantState();
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        MerchantController controller = new MerchantController(
                state, new SignatureVerifier(300), Clock.fixed(NOW, ZoneOffset.UTC), new Random(1));
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        configure("{\"mode\":\"UP\",\"failPercent\":0,\"secrets\":[\"" + SECRET + "\"]}");
    }

    private void configure(String json) throws Exception {
        mvc.perform(put("/admin/config").contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isOk());
    }

    private static String body(String id, String type) {
        return "{\"id\":\"%s\",\"type\":\"%s\",\"version\":1,\"data\":{\"id\":\"%s\"}}".formatted(id, type, UUID.randomUUID());
    }

    private static String signed(String secret, String body, long timestamp) {
        byte[] prefix = (timestamp + ".").getBytes(StandardCharsets.UTF_8);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        byte[] message = new byte[prefix.length + bytes.length];
        System.arraycopy(prefix, 0, message, 0, prefix.length);
        System.arraycopy(bytes, 0, message, prefix.length, bytes.length);
        return "t=" + timestamp + ",v1=" + SignatureVerifier.hmacHex(secret, message);
    }

    private org.springframework.test.web.servlet.ResultActions deliver(String merchant, String body, String header) throws Exception {
        var request = post("/hooks/{merchant}", merchant).contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8)).header("Paymesh-Delivery-Attempt", "1");
        if (header != null) {
            request = request.header("Paymesh-Signature", header);
        }
        return mvc.perform(request);
    }

    private String freshId() {
        return UUID.randomUUID().toString();
    }

    @Test
    void acceptsAValidEventAndRecordsItInOrder() throws Exception {
        String first = body(freshId(), "payment.succeeded");
        String second = body(freshId(), "refund.succeeded");

        deliver("m1", first, signed(SECRET, first, NOW.getEpochSecond())).andExpect(status().isOk());
        deliver("m1", second, signed(SECRET, second, NOW.getEpochSecond())).andExpect(status().isOk());

        mvc.perform(get("/admin/received").param("merchant", "m1"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].type").value("payment.succeeded"))
                .andExpect(jsonPath("$[0].order").value(1))
                .andExpect(jsonPath("$[1].type").value("refund.succeeded"))
                .andExpect(jsonPath("$[1].attempt").value(1));
    }

    @Test
    void anEventSeenAgainIsAcknowledgedButRecordedOnlyOnce() throws Exception {
        String body = body(freshId(), "payment.succeeded");

        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isOk());
        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isOk());

        mvc.perform(get("/admin/received").param("merchant", "m1")).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/admin/state")).andExpect(jsonPath("$.duplicates").value(1)).andExpect(jsonPath("$.accepted").value(1));
    }

    @Test
    void theSameEventIdForAnotherMerchantIsNotADuplicate() throws Exception {
        String body = body(freshId(), "payment.succeeded");

        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isOk());
        deliver("m2", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isOk());

        mvc.perform(get("/admin/received")).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void aWrongSignatureIsRefusedAndCountedAndNothingIsRecorded() throws Exception {
        String body = body(freshId(), "payment.succeeded");

        deliver("m1", body, signed("whsec_wrong", body, NOW.getEpochSecond())).andExpect(status().isUnauthorized());

        mvc.perform(get("/admin/received")).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/admin/state")).andExpect(jsonPath("$.rejected.BAD_SIGNATURE").value(1));
    }

    @Test
    void anOldTimestampIsRefused() throws Exception {
        String body = body(freshId(), "payment.succeeded");

        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond() - 3_600)).andExpect(status().isUnauthorized());

        mvc.perform(get("/admin/state")).andExpect(jsonPath("$.rejected.STALE").value(1));
    }

    @Test
    void aMissingOrMalformedSignatureHeaderIsABadRequest() throws Exception {
        String body = body(freshId(), "payment.succeeded");

        deliver("m1", body, null).andExpect(status().isBadRequest());
        deliver("m1", body, "garbage").andExpect(status().isBadRequest());
    }

    @Test
    void aSignedBodyWithoutAnEventIdIsABadRequest() throws Exception {
        String body = "{\"hello\":\"world\"}";

        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isBadRequest());

        mvc.perform(get("/admin/state")).andExpect(jsonPath("$.rejected.MALFORMED_BODY").value(1));
    }

    @Test
    void aDownMerchantAnswers503AndRecordsNothing() throws Exception {
        configure("{\"mode\":\"DOWN\"}");
        String body = body(freshId(), "payment.succeeded");

        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isServiceUnavailable());

        mvc.perform(get("/admin/received")).andExpect(jsonPath("$", hasSize(0)));
        configure("{\"mode\":\"UP\"}");
        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isOk());
    }

    @Test
    void aFlakyMerchantFailsAboutTheConfiguredShareOfRequests() throws Exception {
        configure("{\"mode\":\"FLAKY\",\"failPercent\":50}");
        int failures = 0;

        for (int i = 0; i < 400; i++) {
            String body = body(freshId(), "payment.succeeded");
            int status = deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andReturn().getResponse().getStatus();
            if (status == 500) {
                failures++;
            }
        }

        org.assertj.core.api.Assertions.assertThat(failures).isBetween(150, 250);
    }

    @Test
    void aSecretRotationCanBeFollowedByAcceptingBothOrOnlyTheNewOne() throws Exception {
        String body = body(freshId(), "payment.succeeded");
        String signedWithOld = signed("whsec_old", body, NOW.getEpochSecond());

        configure("{\"secrets\":[\"whsec_old\",\"whsec_new\"]}");
        deliver("m1", body, signedWithOld).andExpect(status().isOk());

        configure("{\"secrets\":[\"whsec_new\"]}");
        String another = body(freshId(), "payment.succeeded");
        deliver("m1", another, signed("whsec_old", another, NOW.getEpochSecond())).andExpect(status().isUnauthorized());
        deliver("m1", another, signed("whsec_new", another, NOW.getEpochSecond())).andExpect(status().isOk());
    }

    @Test
    void clearingForgetsEverything() throws Exception {
        String body = body(freshId(), "payment.succeeded");
        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isOk());

        mvc.perform(delete("/admin/received")).andExpect(status().isOk());

        mvc.perform(get("/admin/received")).andExpect(jsonPath("$", hasSize(0)));
        deliver("m1", body, signed(SECRET, body, NOW.getEpochSecond())).andExpect(status().isOk()); // new again after a clear
        mvc.perform(get("/admin/received")).andExpect(jsonPath("$", hasSize(1)));
    }
}