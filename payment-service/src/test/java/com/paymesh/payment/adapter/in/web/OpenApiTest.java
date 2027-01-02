package com.paymesh.payment.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.paymesh.payment.PostgresTestSupport;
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
                .andExpect(jsonPath("$.info.title").value("Paymesh Payment API"))
                .andExpect(jsonPath("$.paths['/payments'].post").exists())
                .andExpect(jsonPath("$.paths['/payments/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/routing-rules'].post").exists())
                .andExpect(jsonPath("$.paths['/payments/{paymentId}/refunds'].post").exists())
                .andExpect(jsonPath("$.paths['/refunds/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/webhooks/endpoints'].post").exists())
                .andExpect(jsonPath("$.paths['/webhooks/deliveries'].get").exists())
                .andExpect(jsonPath("$.paths['/webhooks/deliveries/{id}/replay'].post").exists())
                .andExpect(jsonPath("$.paths['/reconciliation/settlement-files'].post").exists())
                .andExpect(jsonPath("$.paths['/reconciliation/settlement-files/fetch'].post").exists())
                .andExpect(jsonPath("$.paths['/reconciliation/runs'].post").exists()) 
                .andExpect(jsonPath("$.paths['/reconciliation/breaks/{id}/resolve'].post").exists());
    }
}