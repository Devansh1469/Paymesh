package com.paymesh.psp.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paymesh.psp.simulator.PspConfig;
import com.paymesh.psp.simulator.PspMode;
import com.paymesh.psp.simulator.PspSimulator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
class SimulatorApiTest {

    private static final String CHARGE = "{\"reference\":\"r-1\",\"amountPaise\":1000}";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private PspSimulator simulator;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        // The simulator is a shared singleton, so every test starts from a fast, healthy alpha.
        simulator.configure("alpha", new PspConfig(0, 0, 0, 0, PspMode.UP));
    }

    @Test
    void approvesAHealthyCharge() throws Exception {
        mvc.perform(post("/psps/alpha/charges").contentType(MediaType.APPLICATION_JSON).content(CHARGE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.pspReference").exists());
    }

    @Test
    void downPspAnswersWith503() throws Exception {
        mvc.perform(put("/admin/psps/alpha").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"errorPercent\":0,\"declinePercent\":0,"
                                + "\"minLatencyMillis\":0,\"maxLatencyMillis\":0,\"mode\":\"DOWN\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/psps/alpha/charges").contentType(MediaType.APPLICATION_JSON).content(CHARGE))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void unknownPspIs404() throws Exception {
        mvc.perform(post("/psps/nope/charges").contentType(MediaType.APPLICATION_JSON).content(CHARGE))
                .andExpect(status().isNotFound());
    }

    @Test
    void inconsistentConfigIs400() throws Exception {
        mvc.perform(put("/admin/psps/alpha").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"errorPercent\":80,\"declinePercent\":40,"
                                + "\"minLatencyMillis\":0,\"maxLatencyMillis\":0,\"mode\":\"UP\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidChargeIs400() throws Exception {
        mvc.perform(post("/psps/alpha/charges").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reference\":\"r-1\",\"amountPaise\":0}"))
                .andExpect(status().isBadRequest());
    }
}