package com.paymesh.ledger;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication; //@SpringBootConfiguration, @EnableAutoConfiguration, @ComponentScan

@SpringBootApplication
public class LedgerServiceApplication{

    public static void main(String[] args){
        // Timestamps are stored as instants. Pinning the zone keeps behaviour identical on every machine
        // and stops the Postgres driver sending a zone name the server may not recognise.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(LedgerServiceApplication.class,args);
    }
}