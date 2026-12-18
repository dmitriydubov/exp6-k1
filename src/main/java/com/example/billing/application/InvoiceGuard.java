package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;

/**
 * Preconditions of operations that settle or cancel an invoice.
 */
final class InvoiceGuard {

    private InvoiceGuard() {
    }

    static void requireOpen(Invoice invoice) {
        if (invoice.status() != InvoiceStatus.OPEN) {
            throw BillingException.unprocessable("INVOICE_NOT_OPEN", invoice.status().name());
        }
    }

    static void requireNoPendingPayment(PendingPaymentQuery pendingPayments, String invoiceId) {
        pendingPayments.findPendingByInvoice(invoiceId).ifPresent(pending -> {
            throw BillingException.conflict("PAYMENT_IN_PROGRESS", pending.id());
        });
    }
}
