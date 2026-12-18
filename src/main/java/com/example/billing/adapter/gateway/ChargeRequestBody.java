package com.example.billing.adapter.gateway;

record ChargeRequestBody(
        String merchantReference,
        String amount,
        String currency,
        String description
) {
}
