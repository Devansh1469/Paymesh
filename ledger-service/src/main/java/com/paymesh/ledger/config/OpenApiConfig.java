package com.paymesh.ledger.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OpenApiConfig {

    @Bean
    OpenAPI ledgerOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Paymesh Ledger API")
                .version("v1")
                .description("Append-only double-entry ledger. Entries are idempotent by reference "
                        + "and balances are derived from postings."));
    }
}