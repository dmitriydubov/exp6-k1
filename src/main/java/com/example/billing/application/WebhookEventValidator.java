package com.example.billing.application;

import com.example.billing.domain.ChargeEventType;
import com.example.billing.domain.GatewayChargeEvent;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Validates webhook fields in the order {@code eventId}, {@code type}, {@code chargeId}, {@code merchantReference},
 * {@code occurredAt}, {@code declineCode}; a blank value counts as absent.
 */
final class WebhookEventValidator {

    private static final Map<String, ChargeEventType> TYPES = Map.of(
            "charge.succeeded", ChargeEventType.CHARGE_SUCCEEDED,
            "charge.declined", ChargeEventType.CHARGE_DECLINED
    );

    private WebhookEventValidator() {
    }

    static GatewayChargeEvent validate(WebhookPayload payload) {
        String eventId = InputValidator.requireText(payload.eventId(), "eventId");
        ChargeEventType type = requireType(payload.type());
        String chargeId = InputValidator.requireText(payload.chargeId(), "chargeId");
        String merchantReference = InputValidator.requireText(payload.merchantReference(), "merchantReference");
        Instant occurredAt = ScalarValidator.requireInstant(payload.occurredAt(), "occurredAt");
        String declineCode = Optional.ofNullable(payload.declineCode())
                .filter(Predicate.not(String::isBlank))
                .map(code -> InputValidator.requireText(code, "declineCode"))
                .orElse(null);
        return new GatewayChargeEvent(eventId, type, chargeId, merchantReference, occurredAt, declineCode);
    }

    private static ChargeEventType requireType(String raw) {
        return Optional.ofNullable(raw)
                .map(TYPES::get)
                .orElseThrow(() -> BillingException.invalid("type"));
    }
}
