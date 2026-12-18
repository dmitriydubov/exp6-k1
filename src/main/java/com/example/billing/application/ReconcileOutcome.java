package com.example.billing.application;

import java.util.function.Predicate;

/**
 * What one reconciliation check did with a pending record.
 */
public enum ReconcileOutcome {
    SUCCEEDED,
    FAILED,
    STILL_PENDING,
    CLOSED_ELSEWHERE;

    static <T> ReconcileOutcome of(SettlementResult<T> result, Predicate<T> succeeded) {
        if (!result.applied()) {
            return CLOSED_ELSEWHERE;
        }
        return succeeded.test(result.value()) ? SUCCEEDED : FAILED;
    }
}
