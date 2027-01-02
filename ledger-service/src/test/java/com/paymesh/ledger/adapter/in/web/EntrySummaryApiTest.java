package com.paymesh.ledger.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paymesh.common.events.LedgerReferences;
import com.paymesh.common.events.PaymentCaptured;
import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.application.CaptureService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

class EntrySummaryApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CaptureService captures;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void answersWithTheTotalsOfTheEntriesThatExist() throws Exception {
        UUID payment = UUID.randomUUID();
        captures.record(PaymentCaptured.of(payment, "m-" + UUID.randomUUID(), "psp-x", 49_900, 998, Instant.parse("2026-12-31T10:00:00Z")));
        String body = "{\"references\":[\"%s\",\"payment:nope\"]}".formatted(LedgerReferences.capture(payment));

        mvc.perform(post("/entries/summaries").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries.length()").value(1))
                .andExpect(jsonPath("$.entries[0].totalPaise").value(49_900));
    }

    @Test
    void anEmptyOrOversizedOrBlankAskIsABadRequest() throws Exception {
        mvc.perform(post("/entries/summaries").contentType(MediaType.APPLICATION_JSON).content("{\"references\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/entries/summaries").contentType(MediaType.APPLICATION_JSON).content("{\"references\":[\" \"]}"))
                .andExpect(status().isBadRequest());
        String tooMany = "{\"references\":[" + "\"a\",".repeat(1_000) + "\"b\"]}";
        mvc.perform(post("/entries/summaries").contentType(MediaType.APPLICATION_JSON).content(tooMany))
                .andExpect(status().isBadRequest());
    }
}