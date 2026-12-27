package com.paymesh.payment;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

// The relay's timer is off so tests call it explicitly and stay deterministic, and topic creation
// is off because these tests have no broker (the Kafka gateway has its own test with a real one).
@SpringBootTest(properties = {"paymesh.ledger.relay.enabled=false", "spring.kafka.admin.auto-create=false"})
public abstract class PostgresTestSupport {

    // One container for the whole test JVM; same major version as infra/docker-compose.yml.
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }
}