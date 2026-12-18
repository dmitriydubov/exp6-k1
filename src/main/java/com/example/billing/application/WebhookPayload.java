package com.example.billing.application;

public record WebhookPayload(
        String eventId,
        String type,
        String chargeId,
        String merchantReference,
        String occurredAt,
        String declineCode
) {
}
