package com.example.billing.application;

import static com.example.billing.application.PaymentServiceTest.assertRefusal;
import static com.example.billing.application.PaymentTestFixture.T0;
import static com.example.billing.application.PaymentTestFixture.money;
import static com.example.billing.application.ScriptedGateway.reply;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.AuditEvent;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RefundServiceTest {

    @Test
    @Tag("risk-money")
    @Tag("risk-atomicity")
    @Tag("risk-race")
    @DisplayName("AC-23: partial refunds grow refundedAmount up to REFUNDED and write PAYMENT_REFUNDED with audit")
    void partialRefundsUpToFullAmount() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");

        RefundResult first = fx.refund(payment.id(), "ref-1", "30.00");

        Refund refund = first.refund();
        assertFalse(first.replayed());
        assertEquals(new Refund(refund.id(), payment.id(), "ref-1", money("30.00"), RefundStatus.SUCCEEDED, "re_1", null,
                T0, T0), refund);
        assertEquals(List.of(new RefundOrder(refund.id(), "ch_1", money("30.00"))), fx.gateway.refunds);
        Payment partial = fx.payment(payment.id());
        assertEquals(money("30.00"), partial.refundedAmount());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, partial.status());
        OutboxEvent event = fx.outboxEvents("PAYMENT_REFUNDED").get(0);
        assertEquals(List.of("PAYMENT", payment.id()), List.of(event.aggregateType(), event.aggregateId()));
        assertEquals(Map.of("paymentId", payment.id(), "refundId", refund.id(), "amount", "30.00", "refundedTotal", "30.00"),
                event.payload());
        AuditEvent audit = fx.audit("PAYMENT", payment.id()).get(1);
        assertEquals(List.of("PAYMENT_REFUNDED", "refundId=" + refund.id() + ",amount=30.00,refundedTotal=30.00"),
                List.of(audit.eventType(), audit.payload()));
        assertEquals(InvoiceStatus.PAID, fx.invoice(payment.invoiceId()).status());

        Refund rest = fx.refund(payment.id(), "ref-2", "90.50").refund();

        assertEquals(RefundStatus.SUCCEEDED, rest.status());
        Payment refunded = fx.payment(payment.id());
        assertEquals(money("120.50"), refunded.refundedAmount());
        assertEquals(PaymentStatus.REFUNDED, refunded.status());
        assertEquals("120.50", fx.outboxEvents("PAYMENT_REFUNDED").get(1).payload().get("refundedTotal"));
        assertRefusal("PAYMENT_NOT_REFUNDABLE", "REFUNDED", () -> fx.refund(payment.id(), "ref-3", "0.01"));
        assertEquals(2, fx.gateway.refunds.size());
    }

    @Test
    @DisplayName("AC-24: refund status FAILED fails the refund and leaves the payment unchanged")
    void failedRefundKeepsPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.gateway.refundRepliesWith(reply(GatewayOutcome.FAILED, "re_2", null, 201));

        Refund refund = fx.refund(payment.id(), "ref-1", "30.00").refund();

        assertEquals(RefundStatus.FAILED, refund.status());
        assertEquals("FAILED", refund.failureReason());
        assertEquals("re_2", refund.gatewayRefundId());
        assertEquals(payment, fx.payment(payment.id()));
        assertTrue(fx.outboxEvents("PAYMENT_REFUNDED").isEmpty());
    }

    @ParameterizedTest(name = "AC-24: gateway {0} fails the refund after one call")
    @ValueSource(ints = {400, 409, 422})
    @DisplayName("AC-24: 400, 409, 422 fail the refund without retries")
    void rejectedRefundFailsWithoutRetry(int httpStatus) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.gateway.refundsAlwaysReply(reply(GatewayOutcome.REJECTED, null, null, httpStatus));

        Refund refund = fx.refund(payment.id(), "ref-1", "30.00").refund();

        assertEquals(1, fx.gateway.refunds.size());
        assertEquals(RefundStatus.FAILED, refund.status());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, refund.failureReason());
        assertNull(refund.gatewayRefundId());
        assertEquals(payment, fx.payment(payment.id()));
    }

    @Test
    @Tag("risk-infra-errors")
    @DisplayName("AC-24: 503 then 201 SUCCEEDED makes two calls with one key; always 503 leaves the refund PENDING")
    void transientRefundFailures() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.gateway.refundRepliesWith(ScriptedGateway.transientFailure());

        Refund retried = fx.refund(payment.id(), "ref-1", "30.00").refund();

        assertEquals(RefundStatus.SUCCEEDED, retried.status());
        assertEquals(2, fx.gateway.refunds.size());
        assertEquals(fx.gateway.refunds.get(0), fx.gateway.refunds.get(1));

        fx.gateway.refundsAlwaysReply(ScriptedGateway.transientFailure());
        RefundResult pending = fx.refund(payment.id(), "ref-2", "10.00");

        assertEquals(5, fx.gateway.refunds.size());
        assertEquals(RefundStatus.PENDING, pending.refund().status());
        assertEquals(pending.refund(), fx.refunds.findById(pending.refund().id()).orElseThrow());
        assertEquals(money("30.00"), fx.payment(payment.id()).refundedAmount());
    }

    @Test
    @Tag("risk-time")
    @DisplayName("AC-24: a refund left PENDING by transient failures is not rewritten while time passes between the calls")
    void pendingRefundIsNotRewritten() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.gateway.refundsAlwaysReply(ScriptedGateway.transientFailure());
        fx.pause.whileWaiting(() -> fx.setNow(fx.billing.clock.instant().plusSeconds(1)));

        Refund pending = fx.refund(payment.id(), "ref-1", "30.00").refund();

        assertEquals(RefundStatus.PENDING, pending.status());
        assertEquals(T0, pending.updatedAt());
        assertEquals(T0, fx.refunds.findById(pending.id()).orElseThrow().updatedAt());
        assertEquals(T0.plusSeconds(2), fx.billing.clock.instant());
    }

    @Test
    @Tag("risk-replay")
    @DisplayName("AC-25: a repeated refund key with the same amount is replayed, another amount is 409")
    void replaysRefundByKey() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        Refund first = fx.refund(payment.id(), "ref-1", "30.00").refund();

        RefundResult same = fx.refund(payment.id(), " ref-1 ", "30");

        assertTrue(same.replayed());
        assertEquals(first, same.refund());
        assertEquals(1, fx.gateway.refunds.size());
        assertRefusal("IDEMPOTENCY_CONFLICT", "ref-1", () -> fx.refund(payment.id(), "ref-1", "31.00"));

        fx.refund(payment.id(), "ref-2", "90.50");
        RefundResult afterFullRefund = fx.refund(payment.id(), "ref-1", "30.00");

        assertTrue(afterFullRefund.replayed());
        assertEquals(first, afterFullRefund.refund());
        assertEquals(2, fx.gateway.refunds.size());
    }

    @Test
    @DisplayName("AC-37: a refund closed by another path before the conditional update is returned with no writes")
    void settlementSkipsRefundClosedElsewhere() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.refunds.closeConcurrentlyOnNextUpdate(current -> new Refund(current.id(), current.paymentId(),
                current.idempotencyKey(), current.amount(), RefundStatus.FAILED, null, "NOT_REFUNDED",
                current.createdAt(), T0));

        RefundResult result = fx.refund(payment.id(), "ref-1", "30.00");

        assertEquals(RefundStatus.FAILED, result.refund().status());
        assertEquals("NOT_REFUNDED", result.refund().failureReason());
        assertFalse(result.replayed());
        assertEquals(payment, fx.payment(payment.id()));
        assertTrue(fx.outboxEvents("PAYMENT_REFUNDED").isEmpty());
    }

    @Test
    @DisplayName("AC-27: refunds are listed per payment in creation order")
    void listsRefunds() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        Payment untouched = fx.succeededPayment("org-b");
        Refund first = fx.refund(payment.id(), "ref-1", "30.00").refund();
        Refund second = fx.refund(payment.id(), "ref-2", "50.00").refund();

        assertEquals(List.of(first, second), fx.queries.listRefunds(payment.id()));
        assertEquals(List.of(), fx.queries.listRefunds(untouched.id()));
        assertRefusal("NOT_FOUND", "unknown-1", () -> fx.queries.listRefunds("unknown-1"));
        assertRefusal("VALIDATION", "paymentId", () -> fx.queries.listRefunds("bad id"));
    }
}
