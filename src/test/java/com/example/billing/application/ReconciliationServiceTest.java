package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static com.example.billing.application.PaymentTestFixture.money;
import static com.example.billing.application.ScriptedGateway.reply;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-time")
class ReconciliationServiceTest {

    private static final Instant BEFORE_THRESHOLD = Instant.parse("2027-03-10T12:14:59Z");
    private static final Instant AT_THRESHOLD = Instant.parse("2027-03-10T12:15:00Z");

    private final PaymentTestFixture fx = new PaymentTestFixture();

    @Test
    @DisplayName("AC-20: a payment younger than stuck-after is not checked")
    void skipsFreshPayments() {
        fx.gateway.chargesAlwaysReply(ScriptedGateway.transientFailure());
        fx.pay(fx.openInvoice("org-a").id(), "pay-1");
        fx.setNow(BEFORE_THRESHOLD);

        assertEquals(new ReconcileReport(0, 0, 0, 0), fx.reconciliation.reconcile());
        assertTrue(fx.gateway.chargeStatusQueries.isEmpty());
    }

    @Test
    @Tag("risk-order")
    @DisplayName("AC-20: SUCCEEDED from the status query pays the invoice at the clock time")
    void succeededStatusPaysInvoice() {
        Payment pending = stuckPayment("org-a");
        fx.gateway.chargeStatusRepliesWith(reply(GatewayOutcome.SUCCEEDED, "ch_7", null, 200));

        ReconcileReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconcileReport(1, 1, 0, 0), report);
        assertEquals(List.of(pending.id()), fx.gateway.chargeStatusQueries);
        Payment paid = fx.payment(pending.id());
        assertEquals(PaymentStatus.SUCCEEDED, paid.status());
        assertEquals("ch_7", paid.chargeId());
        assertEquals(3, paid.attempts());
        assertEquals(AT_THRESHOLD, paid.updatedAt());
        assertEquals(AT_THRESHOLD, fx.invoice(pending.invoiceId()).paidAt());
        assertEquals(InvoiceStatus.PAID, fx.invoice(pending.invoiceId()).status());
        assertEquals("2027-03-10T12:15:00Z", fx.outboxEvents("INVOICE_PAID").get(0).payload().get("paidAt"));
        assertEquals("PAYMENT_SUCCEEDED", fx.audit("PAYMENT", pending.id()).get(0).eventType());

        assertEquals(new ReconcileReport(0, 0, 0, 0), fx.reconciliation.reconcile());
    }

    @Test
    @DisplayName("AC-20: DECLINED and 404 fail the payment; PENDING and transient errors leave it unchanged")
    void otherStatusAnswers() {
        Payment declined = stuckPayment("org-a");
        Payment missing = stuckPayment("org-b");
        Payment stillPending = stuckPayment("org-c");
        Payment unreachable = stuckPayment("org-d");
        fx.gateway.chargeStatusRepliesWith(reply(GatewayOutcome.FAILED, "ch_8", "card_declined", 200),
                reply(GatewayOutcome.NOT_FOUND, null, null, 404), reply(GatewayOutcome.PENDING, "ch_9", null, 200),
                ScriptedGateway.transientFailure());

        ReconcileReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconcileReport(4, 0, 2, 2), report);
        assertEquals(List.of(declined.id(), missing.id(), stillPending.id(), unreachable.id()),
                fx.gateway.chargeStatusQueries);
        assertEquals("DECLINED:card_declined", fx.payment(declined.id()).failureReason());
        assertEquals("ch_8", fx.payment(declined.id()).chargeId());
        assertEquals(PaymentStatus.FAILED, fx.payment(missing.id()).status());
        assertEquals("NOT_CHARGED", fx.payment(missing.id()).failureReason());
        assertEquals(stillPending, fx.payment(stillPending.id()));
        assertEquals(unreachable, fx.payment(unreachable.id()));
        assertEquals(2, fx.outboxEvents("PAYMENT_FAILED").size());
        assertEquals("NOT_CHARGED", fx.outboxEvents("PAYMENT_FAILED").get(1).payload().get("reason"));
    }

    @Test
    @DisplayName("AC-20: a payment closed by a webhook between selection and settlement counts only as checked")
    void paymentClosedElsewhereCountsAsChecked() {
        Payment pending = stuckPayment("org-a");
        fx.gateway.chargeStatusRepliesWith(reply(GatewayOutcome.SUCCEEDED, "ch_7", null, 200));
        fx.payments.closeConcurrentlyOnNextUpdate(current -> new Payment(current.id(), current.invoiceId(),
                current.accountId(), current.idempotencyKey(), current.amount(), current.refundedAmount(),
                PaymentStatus.SUCCEEDED, "ch_webhook", null, current.attempts(), current.createdAt(), T0));

        assertEquals(new ReconcileReport(1, 0, 0, 0), fx.reconciliation.reconcile());
        assertTrue(fx.outbox.events().isEmpty());
        assertEquals("ch_webhook", fx.payment(pending.id()).chargeId());
    }

    @Test
    @DisplayName("AC-21: a stuck refund is closed by the refund status query and counted with payments")
    void reconcilesRefunds() {
        Refund refund = stuckRefund("org-a");
        stuckPaymentWithoutClockMove("org-b");
        fx.setNow(AT_THRESHOLD);
        fx.gateway.refundStatusRepliesWith(reply(GatewayOutcome.SUCCEEDED, "re_7", null, 200));

        ReconcileReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconcileReport(2, 1, 0, 1), report);
        assertEquals(List.of(refund.id()), fx.gateway.refundStatusQueries);
        Refund closed = fx.refunds.findById(refund.id()).orElseThrow();
        assertEquals(RefundStatus.SUCCEEDED, closed.status());
        assertEquals("re_7", closed.gatewayRefundId());
        Payment payment = fx.payment(refund.paymentId());
        assertEquals(money("30.00"), payment.refundedAmount());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, payment.status());
        assertEquals("30.00", fx.outboxEvents("PAYMENT_REFUNDED").get(0).payload().get("refundedTotal"));
    }

    @Test
    @DisplayName("AC-21: refund status FAILED, 404 and transient errors")
    void otherRefundStatusAnswers() {
        Refund failed = stuckRefund("org-a");
        Refund missing = stuckRefundOn(failed.paymentId(), "ref-2");
        Refund unreachable = stuckRefundOn(failed.paymentId(), "ref-3");
        fx.setNow(AT_THRESHOLD);
        fx.gateway.refundStatusRepliesWith(reply(GatewayOutcome.FAILED, "re_8", null, 200),
                reply(GatewayOutcome.NOT_FOUND, null, null, 404), ScriptedGateway.transientFailure());
        Payment before = fx.payment(failed.paymentId());

        assertEquals(new ReconcileReport(3, 0, 2, 1), fx.reconciliation.reconcile());

        assertEquals(List.of(RefundStatus.FAILED, "FAILED", "re_8"), refundState(failed.id()));
        assertEquals(List.of(RefundStatus.FAILED, "NOT_REFUNDED"), refundState(missing.id()).subList(0, 2));
        assertEquals(unreachable, fx.refunds.findById(unreachable.id()).orElseThrow());
        assertEquals(before, fx.payment(failed.paymentId()));
    }

    @Test
    @DisplayName("AC-21: a refund closed elsewhere between selection and settlement counts only as checked")
    void refundClosedElsewhereCountsAsChecked() {
        Refund refund = stuckRefund("org-a");
        fx.setNow(AT_THRESHOLD);
        fx.gateway.refundStatusRepliesWith(reply(GatewayOutcome.SUCCEEDED, "re_7", null, 200));
        fx.refunds.closeConcurrentlyOnNextUpdate(current -> new Refund(current.id(), current.paymentId(),
                current.idempotencyKey(), current.amount(), RefundStatus.FAILED, null, "FAILED", current.createdAt(), T0));

        assertEquals(new ReconcileReport(1, 0, 0, 0), fx.reconciliation.reconcile());
        assertEquals(RefundStatus.FAILED, fx.refunds.findById(refund.id()).orElseThrow().status());
    }

    private Payment stuckPayment(String externalRef) {
        Payment payment = stuckPaymentWithoutClockMove(externalRef);
        fx.setNow(AT_THRESHOLD);
        return payment;
    }

    private Payment stuckPaymentWithoutClockMove(String externalRef) {
        fx.setNow(T0);
        fx.gateway.chargeRepliesWith(ScriptedGateway.transientFailure(), ScriptedGateway.transientFailure(),
                ScriptedGateway.transientFailure());
        return fx.pay(fx.openInvoice(externalRef).id(), "pay-1").payment();
    }

    private Refund stuckRefund(String externalRef) {
        Payment payment = fx.succeededPayment(externalRef);
        return stuckRefundOn(payment.id(), "ref-1");
    }

    private Refund stuckRefundOn(String paymentId, String key) {
        fx.gateway.refundRepliesWith(ScriptedGateway.transientFailure(), ScriptedGateway.transientFailure(),
                ScriptedGateway.transientFailure());
        return fx.refund(paymentId, key, "30.00").refund();
    }

    private List<Object> refundState(String refundId) {
        Refund refund = fx.refunds.findById(refundId).orElseThrow();
        return Arrays.asList(refund.status(), refund.failureReason(), refund.gatewayRefundId());
    }
}
