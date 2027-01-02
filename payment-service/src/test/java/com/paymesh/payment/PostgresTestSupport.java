package com.paymesh.payment;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

// Timers are off so tests call the relay and the refund worker explicitly and stay deterministic. The
// refund batch is large so refunds left pending by other tests cannot crowd out this test's own. Topic
// creation is off because these tests have no broker (the Kafka gateway has its own test with a real one).
@SpringBootTest(properties = {
    "paymesh.ledger.relay.enabled=false",
    "paymesh.ledger.relay.batch-size=500",
    "paymesh.refunds.worker.enabled=false",
    "paymesh.refunds.worker.batch-size=500",
    "paymesh.webhooks.allow-private-addresses=true",
    "paymesh.webhooks.allow-insecure-http=true",
    // The delivery worker is run by hand. A big batch and a small per-endpoint cap keep tests deterministic:
    // leftovers from other tests cannot crowd a test's own deliveries out, and the cap is easy to observe.
    "paymesh.webhooks.delivery.enabled=false",
    "paymesh.webhooks.delivery.batch-size=500",
    "paymesh.webhooks.delivery.per-endpoint-concurrency=3",
    "spring.kafka.admin.auto-create=false",
    "paymesh.payments.recovery.enabled=false",
    "paymesh.payments.recovery.batch-size=500",
})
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