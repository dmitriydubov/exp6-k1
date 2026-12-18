package com.example.billing.domain;

/**
 * Builds a new pending refund.
 */
public final class RefundCalculator {

    private RefundCalculator() {
    }

    public static Refund open(RefundDraft draft) {
        return new Refund(
                draft.id(),
                draft.paymentId(),
                draft.idempotencyKey(),
                draft.amount(),
                RefundStatus.PENDING,
                null,
                null,
                draft.createdAt(),
                draft.createdAt()
        );
    }
}
