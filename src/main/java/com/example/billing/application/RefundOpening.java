package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentCalculator;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundCalculator;
import com.example.billing.domain.RefundDraft;
import java.time.Clock;
import java.util.EnumSet;
import java.util.Set;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a pending refund under the payment row lock, or returns the refund stored for the same key and amount.
 */
public class RefundOpening {

    private static final Set<PaymentStatus> REFUNDABLE = EnumSet.of(PaymentStatus.SUCCEEDED, PaymentStatus.PARTIALLY_REFUNDED);

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final IdGenerator ids;
    private final Clock clock;

    public RefundOpening(PaymentRepository payments, RefundRepository refunds, IdGenerator ids, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public RefundStart open(String paymentId, String idempotencyKey, Money amount) {
        Payment payment = payments.lockById(paymentId).orElseThrow(() -> BillingException.notFound(paymentId));
        return refunds.findByIdempotencyKey(paymentId, idempotencyKey)
                .map(existing -> replay(existing, payment, amount))
                .orElseGet(() -> createPending(payment, idempotencyKey, amount));
    }

    private static RefundStart replay(Refund existing, Payment payment, Money amount) {
        if (!existing.amount().equals(amount)) {
            throw BillingException.conflict("IDEMPOTENCY_CONFLICT", existing.idempotencyKey());
        }
        return new RefundStart(existing, payment.chargeId(), true);
    }

    private RefundStart createPending(Payment payment, String idempotencyKey, Money amount) {
        if (!REFUNDABLE.contains(payment.status())) {
            throw BillingException.unprocessable("PAYMENT_NOT_REFUNDABLE", payment.status().name());
        }
        Money balance = PaymentCalculator.refundableBalance(payment, refunds.sumPendingAmount(payment.id()));
        if (amount.compareTo(balance) > 0) {
            throw BillingException.unprocessable("REFUND_EXCEEDS_PAYMENT", balance.toString());
        }
        Refund created = RefundCalculator.open(new RefundDraft(ids.nextId(), payment.id(), idempotencyKey, amount, clock.instant()));
        refunds.insert(created);
        return new RefundStart(created, payment.chargeId(), false);
    }
}
