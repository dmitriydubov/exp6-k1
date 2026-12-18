package com.example.billing.domain;

import java.time.Instant;
import java.util.Map;

/**
 * Integration event written in the transaction of the state change it announces.
 */
public record OutboxEvent(
        String id,
        String aggregateType,
        String aggregateId,
        String eventType,
        Map<String, String> payload,
        Instant createdAt
) {
}
