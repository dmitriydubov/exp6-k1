package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentBalance;
import com.example.billing.domain.PaymentChange;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends PendingPaymentQuery {

    Optional<Payment> findById(String id);

    Optional<Payment> lockById(String id);

    Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey);

    List<Payment> findByInvoice(String invoiceId);

    List<Payment> findStuckPending(Instant createdAtOrBefore, int limit);

    void insert(Payment payment);

    boolean updateIfPending(String id, PaymentChange change);

    void updateBalance(String id, PaymentBalance balance);
}
