package com.paymesh.ledger;

//imports used when writing Spring Boot integration tests with Testcontainers and PostgreSQL
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry; //register application properties dynamically during tests
import org.springframework.test.context.DynamicPropertySource; //used on a static method that registers dynamic properties
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
public abstract class PostgresTestSupport {

    // One container for the whole test JVM; starting Postgres per class would dominate test time.
    // Same major version as infra/docker-compose.yml. Ryuk removes it when the JVM exits. Ryuk manages cleanup of Docker resources created by Testcontainers.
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