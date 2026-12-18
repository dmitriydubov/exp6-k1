package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentCalculator;
import com.example.billing.domain.PaymentChange;
import com.example.billing.domain.PaymentStatus;
import java.time.Clock;
import java.time.Instant;
import org.springframework.transaction.annotation.Transactional;

/**
 * Closes or updates a pending payment under the invoice row lock: payment, invoice, outbox and audit in one transaction;
 * {@link #settleNow} pays the invoice at the clock time, {@link #settle} at the time the gateway reported.
 */
public class PaymentSettlement {

    private final InvoiceRepository invoices;
    private final PendingTransition<Payment, PaymentChange> transitions;
    private final PaymentJournal journal;
    private final Clock clock;

    public PaymentSettlement(
            InvoiceRepository invoices,
            PendingTransition<Payment, PaymentChange> transitions,
            PaymentJournal journal,
            Clock clock
    ) {
        this.invoices = invoices;
        this.transitions = transitions;
        this.journal = journal;
        this.clock = clock;
    }

    @Transactional
    public SettlementResult<Payment> settle(Payment snapshot, ChargeVerdict verdict, Instant paidAt) {
        Invoice invoice = invoices.lockById(snapshot.invoiceId()).orElseThrow();
        return transitions.apply(snapshot.id(), current -> PaymentCalculator.settle(current, verdict, clock.instant()),
                settled -> recordEffects(invoice, settled, paidAt));
    }

    @Transactional
    public SettlementResult<Payment> settleNow(Payment snapshot, ChargeVerdict verdict) {
        return settle(snapshot, verdict, clock.instant());
    }

    private void recordEffects(Invoice invoice, Payment payment, Instant paidAt) {
        if (payment.status() == PaymentStatus.SUCCEEDED) {
            markInvoicePaid(invoice, payment, paidAt);
        }
        if (payment.status() == PaymentStatus.FAILED) {
            journal.paymentFailed(payment);
        }
    }

    private void markInvoicePaid(Invoice invoice, Payment payment, Instant paidAt) {
        if (!invoices.markPaidIfOpen(invoice.id(), paidAt)) {
            throw BillingException.conflict("CONCURRENT_MODIFICATION", invoice.id());
        }
        journal.paymentSucceeded(invoice, payment, paidAt);
    }
}
