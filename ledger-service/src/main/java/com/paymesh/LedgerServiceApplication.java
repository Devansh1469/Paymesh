package com.paymesh.ledger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication; //@SpringBootConfiguration, @EnableAutoConfiguration, @ComponentScan

@SpringBootApplication
public class LedgerServiceApplication{

    public static void main(String[] args){
        SpringApplication.run(LedgerServiceApplication.class,args);
    }
}