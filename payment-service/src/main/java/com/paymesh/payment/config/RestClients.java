package com.paymesh.payment.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.client.JdkClientHttpRequestFactory; //Connects Java's built-in HttpClient with Spring's HTTP client infrastructure.
import org.springframework.web.client.RestClient;

final class RestClients {

    private RestClients() {}

    static RestClient create(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        // HTTP/1.1 only: our peers gain nothing from the h2c upgrade handshake.
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build();
                
        //Spring's RestClient needs a request factory to execute HTTP requests.
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http); //This is an adapter between two components: Java's HttpClient and Spring's HTTP request infrastructure.
        // Without a read timeout a hung peer would hang the caller with it.
        factory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }
}