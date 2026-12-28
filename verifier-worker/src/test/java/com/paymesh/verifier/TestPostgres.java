package com.paymesh.verifier;

import org.testcontainers.postgresql.PostgreSQLContainer;

/** One PostgreSQL server for the whole test JVM. Each test gets its own database on it. */
final class TestPostgres {

    static final PostgreSQLContainer CONTAINER = new PostgreSQLContainer("postgres:16");

    static {
        CONTAINER.start();
    }

    private TestPostgres() {}
}