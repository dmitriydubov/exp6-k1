package com.example.billing.adapter.gateway;

record RefundRequestBody(
        String chargeId,
        String merchantReference,
        String amount
) {
}
