package com.paymesh.ledger.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paymesh.ledger.PostgresTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

class OpenApiTest extends PostgresTestSupport {

    @Autowired
    private WebApplicationContext context;

    @Test
    void publishesTheContract() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();

        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Paymesh Ledger API"))
                .andExpect(jsonPath("$.paths['/journal-entries'].post").exists())
                .andExpect(jsonPath("$.paths['/accounts/{id}/balance'].get").exists())
                .andExpect(jsonPath("$.paths['/captures'].post").exists())
                .andExpect(jsonPath("$.paths['/refunds'].post").exists())
                .andExpect(jsonPath("$.paths['/entries/summaries'].post").exists());
    }
}