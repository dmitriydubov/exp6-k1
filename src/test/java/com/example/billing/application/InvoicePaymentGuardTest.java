package com.example.billing.application;

import static com.example.billing.application.PaymentServiceTest.assertRefusal;
import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-contract")
@Tag("risk-state")
class InvoicePaymentGuardTest {

    @Test
    @Tag("risk-atomicity")
    @DisplayName("AC-13: manual pay and void are 409 PAYMENT_IN_PROGRESS while a payment is PENDING")
    void manualOperationsWaitForPendingPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment pending = fx.pendingPayment("org-a");
        int auditSize = fx.audit("INVOICE", pending.invoiceId()).size();

        assertRefusal("PAYMENT_IN_PROGRESS", pending.id(), () -> fx.invoiceService.pay(pending.invoiceId()));
        assertRefusal("PAYMENT_IN_PROGRESS", pending.id(), () -> fx.invoiceService.voidInvoice(pending.invoiceId()));

        Invoice unchanged = fx.invoice(pending.invoiceId());
        assertEquals(InvoiceStatus.OPEN, unchanged.status());
        assertNull(unchanged.paidAt());
        assertEquals(auditSize, fx.audit("INVOICE", pending.invoiceId()).size());
        assertEquals(List.of(pending.invoiceId(), pending.invoiceId(), pending.invoiceId(), pending.invoiceId()),
                fx.invoices.lockedIds());
    }

    @Test
    @DisplayName("AC-13: without a PENDING payment manual pay works as before and writes no outbox event")
    void manualPayWithoutPendingPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Instant paidAt = T0.plusSeconds(30);
        fx.setNow(paidAt);

        Invoice paid = fx.invoiceService.pay(invoice.id());

        assertEquals(InvoiceStatus.PAID, paid.status());
        assertEquals(paidAt, paid.paidAt());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
        assertEquals("INVOICE_PAID", fx.audit("INVOICE", invoice.id()).get(1).eventType());
        assertTrue(fx.outbox.events().isEmpty());
        assertRefusal("INVOICE_NOT_OPEN", "PAID", () -> fx.invoiceService.pay(invoice.id()));
    }

    @Test
    @DisplayName("AC-13: an invoice with only a FAILED payment can be voided")
    void voidWithFailedPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargeRepliesWith(ScriptedGateway.reply(GatewayOutcome.REJECTED, null, null, 422));
        fx.pay(invoice.id(), "pay-1");

        Invoice voided = fx.invoiceService.voidInvoice(invoice.id());

        assertEquals(InvoiceStatus.VOID, voided.status());
        assertEquals(InvoiceStatus.VOID, fx.invoice(invoice.id()).status());
        assertRefusal("NOT_FOUND", "unknown-1", () -> fx.invoiceService.voidInvoice("unknown-1"));
        assertRefusal("VALIDATION", "invoiceId", () -> fx.invoiceService.pay("bad id"));
    }
}
