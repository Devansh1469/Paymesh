package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.psp.SimulatorPaymentProvider;
import com.paymesh.payment.application.FixedOrderProviderSelector;
import com.paymesh.payment.domain.provider.PaymentProvider;
import com.paymesh.payment.domain.provider.ProviderSelector;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(PspProperties.class)
class ProviderConfig {

    @Bean
    ProviderSelector providerSelector(PspProperties props) {
        RestClient client = RestClients.create(props.simulatorUrl(), props.connectTimeout(), props.readTimeout());
        List<PaymentProvider> providers = props.providers().stream()
                .<PaymentProvider>map(name -> new SimulatorPaymentProvider(name, client))
                .toList();
        return new FixedOrderProviderSelector(providers);
    }
}