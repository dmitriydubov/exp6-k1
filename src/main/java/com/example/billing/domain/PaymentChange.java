package com.example.billing.domain;

import java.time.Instant;

/**
 * New lifecycle columns of a payment leaving or staying in {@code PENDING}; {@code chargeId} and
 * {@code failureReason} may be absent.
 */
public record PaymentChange(
        PaymentStatus status,
        String chargeId,
        String failureReason,
        int attempts,
        Instant updatedAt
) {
}
