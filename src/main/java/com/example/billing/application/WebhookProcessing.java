package com.example.billing.application;

import com.example.billing.domain.GatewayChargeEvent;
import com.example.billing.domain.Payment;
import java.time.Instant;
import org.springframework.transaction.annotation.Transactional;

/**
 * Accepts a verified webhook event once by {@code eventId} and applies it to the pending payment it names.
 */
public class WebhookProcessing {

    private final GatewayEventRepository events;
    private final PaymentRepository payments;
    private final PaymentSettlement settlement;

    public WebhookProcessing(GatewayEventRepository events, PaymentRepository payments, PaymentSettlement settlement) {
        this.events = events;
        this.payments = payments;
        this.settlement = settlement;
    }

    @Transactional
    public WebhookOutcome process(GatewayChargeEvent event, Instant receivedAt) {
        if (!events.insertIfAbsent(event, receivedAt)) {
            return WebhookOutcome.DUPLICATE;
        }
        return payments.findById(event.merchantReference())
                .map(payment -> apply(payment, event))
                .orElse(WebhookOutcome.UNKNOWN_PAYMENT);
    }

    private WebhookOutcome apply(Payment payment, GatewayChargeEvent event) {
        boolean applied = settlement.settle(payment, ChargeVerdicts.fromEvent(event), event.occurredAt()).applied();
        return applied ? WebhookOutcome.APPLIED : WebhookOutcome.ALREADY_FINAL;
    }
}
