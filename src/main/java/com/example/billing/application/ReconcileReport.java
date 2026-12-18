package com.example.billing.application;

public record ReconcileReport(
        int checked,
        int succeeded,
        int failed,
        int stillPending
) {
}
