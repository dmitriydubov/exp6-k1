package com.example.billing.domain;

import java.util.OptionalInt;

/**
 * Target state of a pending payment: absent {@code chargeId} keeps the stored one, absent attempts keep the stored count.
 */
public record ChargeVerdict(
        PaymentStatus status,
        String chargeId,
        String failureReason,
        OptionalInt attempts
) {
}
