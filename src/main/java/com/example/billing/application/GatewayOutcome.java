package com.example.billing.application;

/**
 * Classified gateway answer: a reported status, a refused request, an unknown operation or a transient failure.
 */
public enum GatewayOutcome {
    SUCCEEDED,
    PENDING,
    FAILED,
    REJECTED,
    NOT_FOUND,
    TRANSIENT
}
