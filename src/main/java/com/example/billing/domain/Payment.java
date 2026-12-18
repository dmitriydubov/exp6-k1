package com.example.billing.domain;

import java.time.Instant;

/**
 * Charge of the full invoice total through the payment gateway; {@code chargeId} and {@code failureReason} may be absent.
 */
public record Payment(
        String id,
        String invoiceId,
        String accountId,
        String idempotencyKey,
        Money amount,
        Money refundedAmount,
        PaymentStatus status,
        String chargeId,
        String failureReason,
        int attempts,
        Instant createdAt,
        Instant updatedAt
) {
}
