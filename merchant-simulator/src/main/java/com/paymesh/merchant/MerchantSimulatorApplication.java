package com.paymesh.merchant;

import java.time.Clock;
import java.util.Random;
import java.util.random.RandomGenerator;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class MerchantSimulatorApplication {

    public static void main(String[] args) {
        SpringApplication.run(MerchantSimulatorApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    // java.util.Random is thread-safe, which matters when several requests arrive at once.
    @Bean
    RandomGenerator random() {
        return new Random();
    }
}