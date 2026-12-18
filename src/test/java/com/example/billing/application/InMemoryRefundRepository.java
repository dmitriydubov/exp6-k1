package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundChange;
import com.example.billing.domain.RefundStatus;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Refunds in insertion order; can simulate another path closing a refund right before a conditional update.
 */
public final class InMemoryRefundRepository implements RefundRepository {

    private final Map<String, Refund> rows = new LinkedHashMap<>();
    private UnaryOperator<Refund> concurrentClosure;

    @Override
    public Optional<Refund> findById(String id) {
        return Optional.ofNullable(rows.get(id));
    }

    @Override
    public Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey) {
        return rows.values().stream()
                .filter(r -> r.paymentId().equals(paymentId) && r.idempotencyKey().equals(idempotencyKey))
                .findAny();
    }

    @Override
    public List<Refund> findByPayment(String paymentId) {
        return rows.values().stream().filter(r -> r.paymentId().equals(paymentId)).toList();
    }

    @Override
    public Money sumPendingAmount(String paymentId) {
        Money sum = Money.ZERO;
        for (Refund refund : findByPayment(paymentId)) {
            if (refund.status() == RefundStatus.PENDING) {
                sum = sum.add(refund.amount());
            }
        }
        return sum;
    }

    @Override
    public List<Refund> findStuckPending(Instant createdAtOrBefore, int limit) {
        return rows.values().stream()
                .filter(r -> r.status() == RefundStatus.PENDING && !r.createdAt().isAfter(createdAtOrBefore))
                .limit(limit)
                .toList();
    }

    @Override
    public void insert(Refund refund) {
        if (rows.putIfAbsent(refund.id(), refund) != null) {
            throw new IllegalStateException("duplicate refund " + refund.id());
        }
    }

    @Override
    public boolean updateIfPending(String id, RefundChange change) {
        if (concurrentClosure != null) {
            rows.put(id, concurrentClosure.apply(rows.get(id)));
            concurrentClosure = null;
            return false;
        }
        Refund current = rows.get(id);
        if (current.status() != RefundStatus.PENDING) {
            return false;
        }
        rows.put(id, new Refund(current.id(), current.paymentId(), current.idempotencyKey(), current.amount(),
                change.status(), change.gatewayRefundId(), change.failureReason(), current.createdAt(), change.updatedAt()));
        return true;
    }

    public void closeConcurrentlyOnNextUpdate(UnaryOperator<Refund> closure) {
        this.concurrentClosure = closure;
    }

    public void put(Refund refund) {
        rows.put(refund.id(), refund);
    }

    public List<Refund> all() {
        return List.copyOf(rows.values());
    }
}
