package com.paymesh.payment.adapter.in.web;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.paymesh.payment.PostgresTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Every rule created here is scoped to a unique merchant, so it can never affect another test's payments. */
class RoutingRuleApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;
    private final String merchant = "m-" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    private String ruleJson(String provider) {
        return """
                {"name":"UPI under 500","effect":"PREFER","provider":"%s","priority":5,
                 "merchantId":"%s","method":"UPI","maxAmountPaise":49999}
                """.formatted(provider, merchant);
    }

    private String createRule() throws Exception {
        String response = mvc.perform(post("/routing-rules").contentType(MediaType.APPLICATION_JSON).content(ruleJson("bravo")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.id");
    }

    @Test
    void createsARule() throws Exception {
        mvc.perform(post("/routing-rules").contentType(MediaType.APPLICATION_JSON).content(ruleJson("bravo")))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.effect").value("PREFER"))
                .andExpect(jsonPath("$.provider").value("bravo"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.maxAmountPaise").value(49_999));
    }

    @Test
    void listsRules() throws Exception {
        String id = createRule();

        mvc.perform(get("/routing-rules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(id)));
    }

    @Test
    void disablesAndReenablesARule() throws Exception {
        String id = createRule();

        mvc.perform(post("/routing-rules/{id}/disable", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));
        mvc.perform(post("/routing-rules/{id}/enable", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void anUnknownProviderIsUnprocessable() throws Exception {
        mvc.perform(post("/routing-rules").contentType(MediaType.APPLICATION_JSON).content(ruleJson("nope")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("known providers")));
    }

    @Test
    void anInvertedAmountRangeIsUnprocessable() throws Exception {
        mvc.perform(post("/routing-rules").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"bad\",\"effect\":\"PREFER\",\"provider\":\"alpha\","
                                + "\"merchantId\":\"%s\",\"minAmountPaise\":500,\"maxAmountPaise\":100}".formatted(merchant)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void anInvalidRequestShapeReturnsFieldErrors() throws Exception {
        mvc.perform(post("/routing-rules").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"provider\":\"alpha\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void anUnknownRuleIsNotFound() throws Exception {
        mvc.perform(post("/routing-rules/{id}/disable", UUID.randomUUID())).andExpect(status().isNotFound());
    }
}