package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentCalculator;
import com.example.billing.domain.PaymentDraft;
import java.time.Clock;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records a pending payment under the invoice row lock, or returns the payment stored for the same key.
 */
public class PaymentOpening {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final IdGenerator ids;
    private final Clock clock;

    public PaymentOpening(InvoiceRepository invoices, PaymentRepository payments, IdGenerator ids, Clock clock) {
        this.invoices = invoices;
        this.payments = payments;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public PaymentResult open(String invoiceId, String idempotencyKey) {
        Invoice invoice = invoices.lockById(invoiceId).orElseThrow(() -> BillingException.notFound(invoiceId));
        return payments.findByIdempotencyKey(invoiceId, idempotencyKey)
                .map(existing -> new PaymentResult(existing, true))
                .orElseGet(() -> createPending(invoice, idempotencyKey));
    }

    private PaymentResult createPending(Invoice invoice, String idempotencyKey) {
        InvoiceGuard.requireOpen(invoice);
        InvoiceGuard.requireNoPendingPayment(payments, invoice.id());
        Payment created = PaymentCalculator.open(new PaymentDraft(ids.nextId(), invoice, idempotencyKey, clock.instant()));
        payments.insert(created);
        return new PaymentResult(created, false);
    }
}
