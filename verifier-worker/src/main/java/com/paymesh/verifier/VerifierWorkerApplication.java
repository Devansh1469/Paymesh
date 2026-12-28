package com.paymesh.verifier;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class VerifierWorkerApplication {

    public static void main(String[] args) {
        // Pinning the zone also avoids legacy names such as Asia/Calcutta, which the PostgreSQL server rejects.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(VerifierWorkerApplication.class, args);
    }
}