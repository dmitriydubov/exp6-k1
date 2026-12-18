package com.example.billing.config;

import com.example.billing.adapter.persistence.JdbcGatewayEventRepository;
import com.example.billing.adapter.persistence.JdbcOutboxRepository;
import com.example.billing.adapter.persistence.JdbcPaymentRepository;
import com.example.billing.adapter.persistence.JdbcRefundRepository;
import com.example.billing.application.GatewayEventRepository;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.RefundRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires JDBC repositories of payments, refunds, outbox events and accepted webhook events.
 */
@Configuration
public class PaymentPersistenceConfiguration {

    @Bean
    public PaymentRepository paymentRepository(JdbcClient jdbc) {
        return new JdbcPaymentRepository(jdbc);
    }

    @Bean
    public RefundRepository refundRepository(JdbcClient jdbc) {
        return new JdbcRefundRepository(jdbc);
    }

    @Bean
    public OutboxRepository outboxRepository(JdbcClient jdbc, JsonMapper json) {
        return new JdbcOutboxRepository(jdbc, json);
    }

    @Bean
    public GatewayEventRepository gatewayEventRepository(JdbcClient jdbc) {
        return new JdbcGatewayEventRepository(jdbc);
    }
}
