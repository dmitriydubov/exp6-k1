package com.example.billing.domain;

/**
 * Charge outcome reported by a payment gateway webhook.
 */
public enum ChargeEventType {
    CHARGE_SUCCEEDED,
    CHARGE_DECLINED
}
