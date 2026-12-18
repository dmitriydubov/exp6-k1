package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundChange;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RefundRepository {

    Optional<Refund> findById(String id);

    Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey);

    List<Refund> findByPayment(String paymentId);

    Money sumPendingAmount(String paymentId);

    List<Refund> findStuckPending(Instant createdAtOrBefore, int limit);

    void insert(Refund refund);

    boolean updateIfPending(String id, RefundChange change);
}
