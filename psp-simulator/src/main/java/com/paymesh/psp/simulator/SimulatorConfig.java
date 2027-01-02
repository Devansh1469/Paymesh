package com.paymesh.psp.simulator;

import java.util.Random;
import java.util.random.RandomGenerator;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SimulatorConfig {

    // java.util.Random is thread-safe, which matters under concurrent load; the newer generators are not.
    @Bean
    RandomGenerator randomGenerator() {
        return new Random();
    }

    @Bean
    Sleeper sleeper() {
        return millis -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while simulating latency", e);
            }
        };
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}