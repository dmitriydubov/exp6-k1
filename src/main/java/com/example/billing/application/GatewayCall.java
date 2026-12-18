package com.example.billing.application;

public record GatewayCall(
        GatewayReply reply,
        int attempts
) {
}
