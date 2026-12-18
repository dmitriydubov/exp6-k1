package com.example.billing.application;

import com.example.billing.domain.Payment;

public record PaymentResult(
        Payment payment,
        boolean replayed
) {
}
