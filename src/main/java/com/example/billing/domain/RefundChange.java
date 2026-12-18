package com.example.billing.domain;

import java.time.Instant;

/**
 * New lifecycle columns of a refund leaving {@code PENDING}; {@code gatewayRefundId} and {@code failureReason} may
 * be absent.
 */
public record RefundChange(
        RefundStatus status,
        String gatewayRefundId,
        String failureReason,
        Instant updatedAt
) {
}
