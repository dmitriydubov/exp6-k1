package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.util.Optional;

public interface PendingPaymentQuery {

    Optional<Payment> findPendingByInvoice(String invoiceId);
}
