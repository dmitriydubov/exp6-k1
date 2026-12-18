package com.example.billing.domain;

/**
 * Stored outbox event awaiting publication; {@code payload} is the stored JSON object.
 */
public record OutboxMessage(
        long seq,
        String id,
        String aggregateType,
        String aggregateId,
        String eventType,
        String payload
) {
}
