package com.example.billing.application;

/**
 * Current state after a settlement step; {@code applied} is false when another path had already closed the record.
 */
public record SettlementResult<T>(
        T value,
        boolean applied
) {
}
