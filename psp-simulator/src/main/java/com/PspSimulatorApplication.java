package com.paymesh.pspsimulator;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication; //@SpringBootConfiguration, @EnableAutoConfiguration, @ComponentScan

@SpringBootApplication
public class PspSimulatorApplication{

    public static void main(String[] args){
        SpringApplication.run(PspSimulatorApplication.class,args);
    }
}