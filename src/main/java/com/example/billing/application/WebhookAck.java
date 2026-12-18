package com.example.billing.application;

public record WebhookAck(
        String eventId,
        WebhookOutcome outcome
) {
}
