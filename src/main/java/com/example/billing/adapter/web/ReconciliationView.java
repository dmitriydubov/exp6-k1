package com.example.billing.adapter.web;

public record ReconciliationView(
        int checked,
        int succeeded,
        int failed,
        int stillPending
) {
}
