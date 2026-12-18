package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.OutboxPayloads;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/**
 * Writes the outbox events and audit entries of payment outcomes in the caller's transaction.
 */
public class PaymentJournal {

    private static final String ENTITY_PAYMENT = "PAYMENT";
    private static final String ENTITY_INVOICE = "INVOICE";
    private static final String INVOICE_PAID = "INVOICE_PAID";

    private final OutboxRepository outbox;
    private final AuditService audit;
    private final IdGenerator ids;
    private final Clock clock;

    public PaymentJournal(OutboxRepository outbox, AuditService audit, IdGenerator ids, Clock clock) {
        this.outbox = outbox;
        this.audit = audit;
        this.ids = ids;
        this.clock = clock;
    }

    public void paymentSucceeded(Invoice invoice, Payment payment, Instant paidAt) {
        append(ENTITY_INVOICE, invoice.id(), INVOICE_PAID, OutboxPayloads.invoicePaid(invoice, payment, paidAt));
        audit.append(ENTITY_PAYMENT, payment.id(), "PAYMENT_SUCCEEDED", "invoiceId=" + payment.invoiceId()
                + ",amount=" + payment.amount() + ",chargeId=" + payment.chargeId());
        audit.append(ENTITY_INVOICE, invoice.id(), INVOICE_PAID, "total=" + invoice.total());
    }

    public void paymentFailed(Payment payment) {
        append(ENTITY_PAYMENT, payment.id(), "PAYMENT_FAILED", OutboxPayloads.paymentFailed(payment));
    }

    public void paymentRefunded(Payment payment, Refund refund) {
        append(ENTITY_PAYMENT, payment.id(), "PAYMENT_REFUNDED", OutboxPayloads.paymentRefunded(payment, refund));
        audit.append(ENTITY_PAYMENT, payment.id(), "PAYMENT_REFUNDED", "refundId=" + refund.id()
                + ",amount=" + refund.amount() + ",refundedTotal=" + payment.refundedAmount());
    }

    private void append(String aggregateType, String aggregateId, String eventType, Map<String, String> payload) {
        outbox.append(new OutboxEvent(ids.nextId(), aggregateType, aggregateId, eventType, payload, clock.instant()));
    }
}
