package com.paymesh.ledger.config;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean; //@Bean tells Spring that the object returned by this method should be registered in the Spring container.
import org.springframework.context.annotation.Configuration; //tells Spring that a class contains configuration instructions.

@Configuration
class ClockConfig {

    /**
     * timestamptz stores microseconds. Truncating here means the value returned by a write
     * is identical to the value a later read returns.
     */
    @Bean
    Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }
}