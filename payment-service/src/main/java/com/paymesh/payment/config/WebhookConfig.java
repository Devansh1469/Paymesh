package com.paymesh.payment.config;

import com.paymesh.payment.adapter.out.crypto.AesGcmSecretCipher;
import com.paymesh.payment.adapter.out.crypto.RandomSecretGenerator;
import com.paymesh.payment.adapter.out.http.JdkHttpWebhookSender;
import com.paymesh.payment.adapter.out.net.InetHostResolver;
import com.paymesh.payment.application.webhook.SecretGenerator;
import com.paymesh.payment.application.webhook.WebhookDeliverySettings;
import com.paymesh.payment.application.webhook.WebhookSettings;
import com.paymesh.payment.domain.webhook.DeliveryBackoff;
import com.paymesh.payment.domain.webhook.HostResolver;
import com.paymesh.payment.domain.webhook.SecretCipher;
import com.paymesh.payment.domain.webhook.WebhookSender;
import com.paymesh.payment.domain.webhook.WebhookSigner;
import com.paymesh.payment.domain.webhook.WebhookUrlPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(WebhookProperties.class)
class WebhookConfig {

    private static final Logger log = LoggerFactory.getLogger(WebhookConfig.class);
    private static final String DEV_KEY = "dev-only-key-do-not-use-in-production";

    @Bean
    HostResolver hostResolver() {
        return new InetHostResolver();
    }

    @Bean
    WebhookUrlPolicy webhookUrlPolicy(WebhookProperties props, HostResolver resolver) {
        if (props.allowPrivateAddresses() || props.allowInsecureHttp()) {
            log.warn("webhook URL checks are relaxed (private addresses: {}, plain http: {}). "
                    + "Never run like this where merchants can register their own endpoints.",
                    props.allowPrivateAddresses(), props.allowInsecureHttp());
        }
        return new WebhookUrlPolicy(props.allowInsecureHttp(), props.allowPrivateAddresses(), resolver);
    }

    @Bean
    SecretCipher secretCipher(WebhookProperties props) {
        if (DEV_KEY.equals(props.secretEncryptionKey())) {
            log.warn("webhook secrets are encrypted with the development key. Set WEBHOOK_SECRET_KEY to a long random value.");
        }
        return new AesGcmSecretCipher(props.secretEncryptionKey());
    }

    @Bean
    SecretGenerator secretGenerator() {
        return new RandomSecretGenerator();
    }

    @Bean
    WebhookSigner webhookSigner() {
        return new WebhookSigner();
    }

    @Bean
    WebhookSettings webhookSettings(WebhookProperties props) {
        return new WebhookSettings(props.defaultSecretOverlap(), props.maxEndpointsPerMerchant());
    }

    @Bean
    WebhookSender webhookSender(WebhookProperties props, WebhookUrlPolicy policy) {
        WebhookProperties.Delivery delivery = props.delivery();
        return new JdkHttpWebhookSender(policy, delivery.connectTimeout(), delivery.requestTimeout());
    }

    @Bean
    WebhookDeliverySettings webhookDeliverySettings(WebhookProperties props) {
        WebhookProperties.Delivery delivery = props.delivery();
        return new WebhookDeliverySettings(
                delivery.lease(),
                delivery.batchSize(),
                delivery.perEndpointConcurrency(),
                delivery.giveUpAfter(),
                new DeliveryBackoff(delivery.baseBackoff(), delivery.maxBackoff()));
    }
}