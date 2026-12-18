package com.paymesh.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication; //@SpringBootConfiguration, @EnableAutoConfiguration, @ComponentScan

@SpringBootApplication
public class PaymentServiceApplication{

    public static void main(String[] args){
        SpringApplication.run(PaymentServiceApplication.class,args);
    }
}