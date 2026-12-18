package com.example.billing.domain;

import java.time.Instant;

/**
 * Validated charge notification of the payment gateway; {@code declineCode} may be absent.
 */
public record GatewayChargeEvent(
        String eventId,
        ChargeEventType type,
        String chargeId,
        String merchantReference,
        Instant occurredAt,
        String declineCode
) {
}
