package com.example.billing.domain;

/**
 * Gateway answer about a pending refund: the target status, the gateway refund id and the failure reason, if any.
 */
public record RefundVerdict(
        RefundStatus status,
        String gatewayRefundId,
        String failureReason
) {
}
