package com.example.billing.domain;

import java.time.Instant;

public record PaymentDraft(
        String id,
        Invoice invoice,
        String idempotencyKey,
        Instant createdAt
) {
}
