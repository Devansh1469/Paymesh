package com.paymesh.payment.config;

import com.paymesh.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
class KafkaTopicsConfig {

    // Identical to the ledger's declaration, which is harmless: whichever service starts first
    // creates the topic, and neither depends on the other starting first. Single-node broker,
    // so replication factor 1.
    @Bean
    NewTopic paymentCapturedTopic() {
        return TopicBuilder.name(Topics.PAYMENT_CAPTURED).partitions(3).replicas(1).build();
    }
    
        @Bean
    NewTopic paymentRefundedTopic() {
        return TopicBuilder.name(Topics.PAYMENT_REFUNDED).partitions(3).replicas(1).build();
    }
}