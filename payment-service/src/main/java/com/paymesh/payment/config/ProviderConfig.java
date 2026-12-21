package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.psp.SimulatorPaymentProvider;
import com.paymesh.payment.application.FixedOrderProviderSelector;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import java.net.http.HttpClient;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(PspProperties.class)
class ProviderConfig {

    @Bean
    ProviderSelector providerSelector(PspProperties props) {
        // HTTP/1.1 only: the simulator gains nothing from the h2c upgrade handshake.
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(props.connectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        // Without a read timeout a hung PSP would hang the payment with it.
        factory.setReadTimeout(props.readTimeout());

        RestClient client = RestClient.builder()
                .baseUrl(props.simulatorUrl())
                .requestFactory(factory)
                .build();
        List<PaymentProvider> providers = props.providers().stream()
                .<PaymentProvider>map(name -> new SimulatorPaymentProvider(name, client))
                .toList();
        return new FixedOrderProviderSelector(providers);
    }
}