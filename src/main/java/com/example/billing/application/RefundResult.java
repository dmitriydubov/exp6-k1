package com.example.billing.application;

import com.example.billing.domain.Refund;

public record RefundResult(
        Refund refund,
        boolean replayed
) {
}
