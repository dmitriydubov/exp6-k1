package com.example.billing.application;

/**
 * Gateway answer: {@code reference} is the charge or refund identifier, {@code httpStatus} is 0 without a response.
 */
public record GatewayReply(
        GatewayOutcome outcome,
        String reference,
        String declineCode,
        int httpStatus
) {
}
