package com.example.billing.domain;

import java.time.Instant;

/**
 * Refunded total and status of a payment after a successful refund.
 */
public record PaymentBalance(
        Money refundedAmount,
        PaymentStatus status,
        Instant updatedAt
) {
}
