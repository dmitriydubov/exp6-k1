package com.example.billing.application;

import com.example.billing.domain.Money;

public record RefundOrder(
        String refundId,
        String chargeId,
        Money amount
) {
}
