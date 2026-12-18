package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentCalculator;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundChange;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundVerdict;
import java.time.Clock;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closes a pending refund under the payment row lock: refund, payment balance, outbox and audit in one transaction.
 * A verdict that keeps the refund {@code PENDING} writes nothing and returns the current state.
 */
public class RefundSettlement {

    private final PaymentRepository payments;
    private final PendingTransition<Refund, RefundChange> transitions;
    private final PaymentJournal journal;
    private final Clock clock;

    public RefundSettlement(
            PaymentRepository payments,
            PendingTransition<Refund, RefundChange> transitions,
            PaymentJournal journal,
            Clock clock
    ) {
        this.payments = payments;
        this.transitions = transitions;
        this.journal = journal;
        this.clock = clock;
    }

    @Transactional
    public SettlementResult<Refund> settle(Refund snapshot, RefundVerdict verdict) {
        Payment payment = payments.lockById(snapshot.paymentId()).orElseThrow();
        if (verdict.status() == RefundStatus.PENDING) {
            return transitions.current(snapshot.id());
        }
        RefundChange change = new RefundChange(verdict.status(), verdict.gatewayRefundId(), verdict.failureReason(),
                clock.instant());
        return transitions.apply(snapshot.id(), current -> change, settled -> applyToPayment(payment, settled));
    }

    private void applyToPayment(Payment payment, Refund refund) {
        if (refund.status() != RefundStatus.SUCCEEDED) {
            return;
        }
        payments.updateBalance(payment.id(), PaymentCalculator.applyRefund(payment, refund.amount(), clock.instant()));
        journal.paymentRefunded(payments.findById(payment.id()).orElseThrow(), refund);
    }
}
