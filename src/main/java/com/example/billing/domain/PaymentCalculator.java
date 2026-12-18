package com.example.billing.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * Builds a new payment, the change a gateway outcome makes to a pending one and its balance after a refund.
 */
public final class PaymentCalculator {

    private PaymentCalculator() {
    }

    public static Payment open(PaymentDraft draft) {
        Invoice invoice = draft.invoice();
        return new Payment(
                draft.id(),
                invoice.id(),
                invoice.accountId(),
                draft.idempotencyKey(),
                invoice.total(),
                Money.ZERO,
                PaymentStatus.PENDING,
                null,
                null,
                0,
                draft.createdAt(),
                draft.createdAt()
        );
    }

    public static PaymentChange settle(Payment current, ChargeVerdict verdict, Instant now) {
        return new PaymentChange(
                verdict.status(),
                Optional.ofNullable(verdict.chargeId()).orElse(current.chargeId()),
                verdict.failureReason(),
                verdict.attempts().orElse(current.attempts()),
                now
        );
    }

    public static PaymentBalance applyRefund(Payment current, Money refunded, Instant now) {
        Money total = current.refundedAmount().add(refunded);
        PaymentStatus status = total.compareTo(current.amount()) < 0
                ? PaymentStatus.PARTIALLY_REFUNDED
                : PaymentStatus.REFUNDED;
        return new PaymentBalance(total, status, now);
    }

    public static Money refundableBalance(Payment payment, Money pendingRefunds) {
        return payment.amount().subtract(payment.refundedAmount()).subtract(pendingRefunds);
    }
}
