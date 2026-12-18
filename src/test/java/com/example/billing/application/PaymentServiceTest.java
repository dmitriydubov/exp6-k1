package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static com.example.billing.application.PaymentTestFixture.money;
import static com.example.billing.application.ScriptedGateway.reply;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.AuditEvent;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentServiceTest {

    @Test
    @Tag("risk-atomicity")
    @Tag("risk-race")
    @DisplayName("AC-1: 201 SUCCEEDED closes the payment, pays the invoice and writes INVOICE_PAID with two audit events")
    void successfulChargePaysInvoice() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");

        PaymentResult result = fx.pay(invoice.id(), "pay-1");

        Payment payment = result.payment();
        assertFalse(result.replayed());
        assertEquals(new Payment(payment.id(), invoice.id(), invoice.accountId(), "pay-1", money("120.50"), money("0.00"),
                PaymentStatus.SUCCEEDED, "ch_1", null, 1, T0, T0), payment);
        assertEquals(payment, fx.payment(payment.id()));
        assertEquals(List.of(new ChargeOrder(payment.id(), invoice.id(), money("120.50"))), fx.gateway.charges);
        Invoice paid = fx.invoice(invoice.id());
        assertEquals(InvoiceStatus.PAID, paid.status());
        assertEquals(T0, paid.paidAt());
        assertEquals(List.of(invoice.id(), invoice.id()), fx.invoices.lockedIds());
        OutboxEvent event = fx.outbox.events().get(0);
        assertEquals(1, fx.outbox.events().size());
        assertEquals(List.of("INVOICE", invoice.id(), "INVOICE_PAID", T0),
                List.of(event.aggregateType(), event.aggregateId(), event.eventType(), event.createdAt()));
        assertEquals(Map.of("invoiceId", invoice.id(), "accountId", invoice.accountId(),
                "subscriptionId", invoice.subscriptionId(), "paymentId", payment.id(), "amount", "120.50",
                "paidAt", "2027-03-10T12:00:00Z"), event.payload());
        List<AuditEvent> paymentAudit = fx.audit("PAYMENT", payment.id());
        assertEquals(1, paymentAudit.size());
        assertEquals("PAYMENT_SUCCEEDED", paymentAudit.get(0).eventType());
        assertEquals("invoiceId=" + invoice.id() + ",amount=120.50,chargeId=ch_1", paymentAudit.get(0).payload());
        AuditEvent invoicePaid = fx.audit("INVOICE", invoice.id()).get(1);
        assertEquals(List.of("INVOICE_PAID", "total=120.50", T0),
                List.of(invoicePaid.eventType(), invoicePaid.payload(), invoicePaid.occurredAt()));
    }

    @Test
    @DisplayName("AC-4: DECLINED fails the payment with DECLINED:<code>, leaves the invoice OPEN and allows a new key")
    void declinedChargeLeavesInvoiceOpen() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargeRepliesWith(reply(GatewayOutcome.FAILED, "ch_3", "insufficient_funds", 201));

        Payment declined = fx.pay(invoice.id(), "pay-1").payment();

        assertEquals(PaymentStatus.FAILED, declined.status());
        assertEquals("DECLINED:insufficient_funds", declined.failureReason());
        assertEquals("ch_3", declined.chargeId());
        assertEquals(1, declined.attempts());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertNull(fx.invoice(invoice.id()).paidAt());
        OutboxEvent failed = fx.outbox.events().get(0);
        assertEquals(List.of("PAYMENT", declined.id(), "PAYMENT_FAILED"),
                List.of(failed.aggregateType(), failed.aggregateId(), failed.eventType()));
        assertEquals(Map.of("paymentId", declined.id(), "invoiceId", invoice.id(), "reason", "DECLINED:insufficient_funds"),
                failed.payload());
        assertTrue(fx.audit("PAYMENT", declined.id()).isEmpty());

        Payment second = fx.pay(invoice.id(), "pay-2").payment();
        assertEquals(PaymentStatus.SUCCEEDED, second.status());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
    }

    @Test
    @DisplayName("AC-4: DECLINED without a decline code gives the reason DECLINED:")
    void declinedWithoutCode() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargeRepliesWith(reply(GatewayOutcome.FAILED, "ch_3", null, 201));

        Payment declined = fx.pay(invoice.id(), "pay-1").payment();

        assertEquals("DECLINED:", declined.failureReason());
        assertEquals("DECLINED:", fx.outbox.events().get(0).payload().get("reason"));
    }

    @ParameterizedTest(name = "AC-5: gateway {0} fails the payment after one call")
    @ValueSource(ints = {400, 409, 422})
    @DisplayName("AC-5: 400, 409, 422 from the gateway fail the payment without retries")
    void rejectedChargeFailsWithoutRetry(int httpStatus) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargesAlwaysReply(reply(GatewayOutcome.REJECTED, null, null, httpStatus));

        Payment rejected = fx.pay(invoice.id(), "pay-1").payment();

        assertEquals(1, fx.gateway.charges.size());
        assertTrue(fx.pause.durations().isEmpty());
        assertEquals(PaymentStatus.FAILED, rejected.status());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, rejected.failureReason());
        assertNull(rejected.chargeId());
        assertEquals(1, rejected.attempts());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, fx.outboxEvents("PAYMENT_FAILED").get(0).payload().get("reason"));
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
    }

    @Test
    @Tag("risk-infra-errors")
    @DisplayName("AC-7: transient failures on every call leave the payment PENDING after max-attempts calls")
    void exhaustedRetriesLeavePaymentPending() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargesAlwaysReply(ScriptedGateway.transientFailure());

        PaymentResult result = fx.pay(invoice.id(), "pay-1");

        Payment pending = result.payment();
        assertEquals(3, fx.gateway.charges.size());
        assertEquals(PaymentStatus.PENDING, pending.status());
        assertNull(pending.chargeId());
        assertNull(pending.failureReason());
        assertEquals(3, pending.attempts());
        assertEquals(pending, fx.payment(pending.id()));
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.outbox.events().isEmpty());
    }

    @Test
    @DisplayName("AC-7: with max-attempts 1 a transient failure makes exactly one call")
    void singleAttemptMakesOneCall() {
        PaymentTestFixture fx = new PaymentTestFixture(new RetrySettings(1, Duration.ofMillis(200)));
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargesAlwaysReply(ScriptedGateway.transientFailure());

        Payment pending = fx.pay(invoice.id(), "pay-1").payment();

        assertEquals(1, fx.gateway.charges.size());
        assertEquals(1, pending.attempts());
        assertEquals(PaymentStatus.PENDING, pending.status());
    }

    @Test
    @DisplayName("AC-3: 201 PENDING keeps the payment PENDING with the charge id and writes no outbox or audit")
    void pendingChargeKeepsChargeId() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargeRepliesWith(reply(GatewayOutcome.PENDING, "ch_2", null, 201));

        Payment pending = fx.pay(invoice.id(), "pay-1").payment();

        assertEquals(PaymentStatus.PENDING, pending.status());
        assertEquals("ch_2", pending.chargeId());
        assertEquals(1, pending.attempts());
        assertEquals(pending, fx.payment(pending.id()));
        assertTrue(fx.outbox.events().isEmpty());
        assertTrue(fx.audit("PAYMENT", pending.id()).isEmpty());
    }

    @Test
    @Tag("risk-replay")
    @Tag("risk-state")
    @DisplayName("AC-10: a repeated key returns the stored payment, even for a PAID invoice, without calling the gateway")
    void replayReturnsStoredPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Payment first = fx.pay(invoice.id(), "pay-1").payment();
        int auditSize = fx.audit("INVOICE", invoice.id()).size();

        PaymentResult replay = fx.pay(invoice.id(), " pay-1 ");

        assertTrue(replay.replayed());
        assertEquals(first, replay.payment());
        assertEquals(1, fx.gateway.charges.size());
        assertEquals(1, fx.outbox.events().size());
        assertEquals(auditSize, fx.audit("INVOICE", invoice.id()).size());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
    }

    @Test
    @Tag("risk-replay")
    @DisplayName("AC-10: a repeated key after a declined charge returns the FAILED payment")
    void replayReturnsFailedPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargeRepliesWith(reply(GatewayOutcome.FAILED, "ch_3", "insufficient_funds", 201));
        Payment failed = fx.pay(invoice.id(), "pay-1").payment();

        PaymentResult replay = fx.pay(invoice.id(), "pay-1");

        assertTrue(replay.replayed());
        assertEquals(failed, replay.payment());
        assertEquals(PaymentStatus.FAILED, replay.payment().status());
        assertEquals(1, fx.gateway.charges.size());
    }

    @Test
    @DisplayName("AC-37: a payment closed by another path before the conditional update is returned as is, with no writes")
    void settlementSkipsPaymentClosedElsewhere() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.payments.closeConcurrentlyOnNextUpdate(current -> new Payment(current.id(), current.invoiceId(),
                current.accountId(), current.idempotencyKey(), current.amount(), current.refundedAmount(),
                PaymentStatus.SUCCEEDED, "ch_webhook", null, 0, current.createdAt(), T0));

        PaymentResult result = fx.pay(invoice.id(), "pay-1");

        assertEquals(PaymentStatus.SUCCEEDED, result.payment().status());
        assertEquals("ch_webhook", result.payment().chargeId());
        assertEquals(0, result.payment().attempts());
        assertFalse(result.replayed());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.outbox.events().isEmpty());
        assertTrue(fx.audit("PAYMENT", result.payment().id()).isEmpty());
    }

    @Test
    @DisplayName("AC-37: an invoice that is no longer OPEN rolls the success step back with CONCURRENT_MODIFICATION")
    void refusedInvoiceTransitionFailsTheStep() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.invoices.refusePaidTransition();

        BillingException conflict = assertThrows(BillingException.class, () -> fx.pay(invoice.id(), "pay-1"));

        assertEquals("CONCURRENT_MODIFICATION", conflict.code());
        assertEquals(invoice.id(), conflict.detail());
        assertTrue(fx.outbox.events().isEmpty());
    }

    @Test
    @DisplayName("AC-12: payments are read by id and listed per invoice in creation order")
    void readsPayments() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Invoice empty = fx.openInvoice("org-b");
        fx.gateway.chargeRepliesWith(reply(GatewayOutcome.FAILED, "ch_3", "insufficient_funds", 201));
        Payment failed = fx.pay(invoice.id(), "pay-1").payment();
        Payment succeeded = fx.pay(invoice.id(), "pay-2").payment();

        assertEquals(succeeded, fx.queries.getPayment(" " + succeeded.id() + " "));
        assertEquals(List.of(failed, succeeded), fx.queries.listPayments(invoice.id()));
        assertEquals(List.of(), fx.queries.listPayments(empty.id()));
        assertRefusal("NOT_FOUND", "unknown-1", () -> fx.queries.getPayment("unknown-1"));
        assertRefusal("NOT_FOUND", "unknown-1", () -> fx.queries.listPayments("unknown-1"));
        assertRefusal("VALIDATION", "paymentId", () -> fx.queries.getPayment("bad id"));
        assertRefusal("VALIDATION", "invoiceId", () -> fx.queries.listPayments("bad id"));
    }

    static void assertRefusal(String code, String detail, Executable call) {
        BillingException refusal = assertThrows(BillingException.class, call);
        assertEquals(List.of(code, detail), List.of(refusal.code(), refusal.detail()));
    }
}
