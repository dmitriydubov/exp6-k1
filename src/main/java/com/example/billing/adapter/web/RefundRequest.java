package com.example.billing.adapter.web;

public record RefundRequest(String idempotencyKey, String amount) {
}
