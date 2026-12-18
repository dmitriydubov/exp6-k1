package com.example.billing.adapter.gateway;

record ChargeResponseBody(
        String chargeId,
        String status,
        String declineCode
) {
}
