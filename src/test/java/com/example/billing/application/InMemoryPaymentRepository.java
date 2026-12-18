package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentBalance;
import com.example.billing.domain.PaymentChange;
import com.example.billing.domain.PaymentStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Payments in insertion order; can simulate another path closing a payment right before a conditional update.
 */
public final class InMemoryPaymentRepository implements PaymentRepository {

    private final Map<String, Payment> rows = new LinkedHashMap<>();
    private final List<String> locked = new ArrayList<>();
    private UnaryOperator<Payment> concurrentClosure;

    @Override
    public Optional<Payment> findById(String id) {
        return Optional.ofNullable(rows.get(id));
    }

    @Override
    public Optional<Payment> lockById(String id) {
        locked.add(id);
        return findById(id);
    }

    @Override
    public Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey) {
        return rows.values().stream()
                .filter(p -> p.invoiceId().equals(invoiceId) && p.idempotencyKey().equals(idempotencyKey))
                .findAny();
    }

    @Override
    public Optional<Payment> findPendingByInvoice(String invoiceId) {
        return rows.values().stream()
                .filter(p -> p.invoiceId().equals(invoiceId) && p.status() == PaymentStatus.PENDING)
                .findAny();
    }

    @Override
    public List<Payment> findByInvoice(String invoiceId) {
        return rows.values().stream().filter(p -> p.invoiceId().equals(invoiceId)).toList();
    }

    @Override
    public List<Payment> findStuckPending(Instant createdAtOrBefore, int limit) {
        return rows.values().stream()
                .filter(p -> p.status() == PaymentStatus.PENDING && !p.createdAt().isAfter(createdAtOrBefore))
                .limit(limit)
                .toList();
    }

    @Override
    public void insert(Payment payment) {
        if (rows.putIfAbsent(payment.id(), payment) != null) {
            throw new IllegalStateException("duplicate payment " + payment.id());
        }
    }

    @Override
    public boolean updateIfPending(String id, PaymentChange change) {
        if (concurrentClosure != null) {
            rows.put(id, concurrentClosure.apply(rows.get(id)));
            concurrentClosure = null;
            return false;
        }
        Payment current = rows.get(id);
        if (current.status() != PaymentStatus.PENDING) {
            return false;
        }
        rows.put(id, new Payment(current.id(), current.invoiceId(), current.accountId(), current.idempotencyKey(),
                current.amount(), current.refundedAmount(), change.status(), change.chargeId(), change.failureReason(),
                change.attempts(), current.createdAt(), change.updatedAt()));
        return true;
    }

    @Override
    public void updateBalance(String id, PaymentBalance balance) {
        Payment current = rows.get(id);
        rows.put(id, new Payment(current.id(), current.invoiceId(), current.accountId(), current.idempotencyKey(),
                current.amount(), balance.refundedAmount(), balance.status(), current.chargeId(), current.failureReason(),
                current.attempts(), current.createdAt(), balance.updatedAt()));
    }

    public void closeConcurrentlyOnNextUpdate(UnaryOperator<Payment> closure) {
        this.concurrentClosure = closure;
    }

    public void put(Payment payment) {
        rows.put(payment.id(), payment);
    }

    public List<Payment> all() {
        return List.copyOf(rows.values());
    }

    public List<String> lockedIds() {
        return List.copyOf(locked);
    }
}
