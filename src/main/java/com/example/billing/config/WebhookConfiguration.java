package com.example.billing.config;

import com.example.billing.adapter.web.JacksonWebhookPayloadReader;
import com.example.billing.application.GatewayEventRepository;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentSettlement;
import com.example.billing.application.WebhookProcessing;
import com.example.billing.application.WebhookService;
import com.example.billing.application.WebhookSignatureVerifier;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the webhook receiver: signature check, body reader and the transactional processing step.
 */
@Configuration
public class WebhookConfiguration {

    @Bean
    public WebhookProcessing webhookProcessing(
            GatewayEventRepository events,
            PaymentRepository payments,
            PaymentSettlement paymentSettlement
    ) {
        return new WebhookProcessing(events, payments, paymentSettlement);
    }

    @Bean
    public WebhookService webhookService(
            GatewayProperties gateway,
            JsonMapper json,
            WebhookProcessing webhookProcessing,
            Clock clock
    ) {
        WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
                gateway.webhookSecret(), gateway.signatureTolerance(), clock);
        return new WebhookService(verifier, new JacksonWebhookPayloadReader(json), webhookProcessing, clock);
    }
}
