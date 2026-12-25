package com.paymesh.payment.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OpenApiConfig {

    @Bean
    OpenAPI paymentOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Paymesh Payment API")
                .version("v1")
                .description("Creates payments, routes them across PSPs with failover, and queues "
                        + "the money movement for the ledger. Every create call is idempotent."));
    }
}