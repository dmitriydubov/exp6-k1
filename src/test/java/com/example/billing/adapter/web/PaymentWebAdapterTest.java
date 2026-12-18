package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.web.ApiViews.ErrorView;
import com.example.billing.application.BillingException;
import com.example.billing.application.GatewayOutcome;
import com.example.billing.application.PaymentResult;
import com.example.billing.application.PaymentTestFixture;
import com.example.billing.application.RefundResult;
import com.example.billing.application.ScriptedGateway;
import com.example.billing.application.WebhookSigner;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class PaymentWebAdapterTest {

    private final PaymentTestFixture fx = new PaymentTestFixture();
    private final PaymentController payments = new PaymentController(fx.paymentService, fx.queries);
    private final RefundController refunds = new RefundController(fx.refundService, fx.queries);

    @Test
    @DisplayName("AC-1: a new payment is 201 with the payment view; a replay is 200 with replayed true")
    void paymentEndpoints() {
        Invoice invoice = fx.openInvoice("org-a");

        ResponseEntity<PaymentView> created = payments.pay(invoice.id(), new PaymentRequest("pay-1"));
        ResponseEntity<PaymentView> replay = payments.pay(invoice.id(), new PaymentRequest("pay-1"));

        PaymentView view = created.getBody();
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals(new PaymentView(view.id(), invoice.id(), invoice.accountId(), "120.50", "0.00", "SUCCEEDED", "ch_1",
                null, 1, "2027-03-10T12:00:00Z", "2027-03-10T12:00:00Z", false), view);
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertTrue(replay.getBody().replayed());
        assertEquals(view.id(), replay.getBody().id());
        assertEquals(view, payments.get(view.id()));
        assertEquals(List.of(view), payments.listByInvoice(invoice.id()));
    }

    @Test
    @DisplayName("AC-3: a payment left PENDING by the gateway is 202")
    void pendingPaymentIsAccepted() {
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.chargeRepliesWith(ScriptedGateway.reply(GatewayOutcome.PENDING, "ch_2", null, 201));

        ResponseEntity<PaymentView> accepted = payments.pay(invoice.id(), new PaymentRequest("pay-1"));

        assertEquals(HttpStatus.ACCEPTED, accepted.getStatusCode());
        assertEquals("PENDING", accepted.getBody().status());
        assertEquals("ch_2", accepted.getBody().chargeId());
    }

    @Test
    @DisplayName("AC-37: a payment or refund closed by another path is answered with its state and 201")
    void closedElsewhereIsCreated() {
        Payment payment = new Payment("pay-x", "inv-1", "acc-1", "pay-1", PaymentTestFixture.money("120.50"),
                PaymentTestFixture.money("0.00"), PaymentStatus.FAILED, null, "NOT_CHARGED", 3, PaymentTestFixture.T0,
                PaymentTestFixture.T0);
        Refund refund = new Refund("ref-x", "pay-x", "ref-1", PaymentTestFixture.money("30.00"), RefundStatus.FAILED, null,
                "NOT_REFUNDED", PaymentTestFixture.T0, PaymentTestFixture.T0);

        assertEquals(HttpStatus.CREATED, PaymentViewMapper.paymentStatus(new PaymentResult(payment, false)));
        assertEquals(HttpStatus.CREATED, PaymentViewMapper.refundStatus(new RefundResult(refund, false)));
    }

    @Test
    @DisplayName("AC-23: a new refund is 201, a pending one 202 and a replay 200; refunds are listed per payment")
    void refundEndpoints() {
        Payment payment = fx.succeededPayment("org-a");

        ResponseEntity<RefundView> created = refunds.refund(payment.id(), new RefundRequest("ref-1", "30.00"));
        ResponseEntity<RefundView> replay = refunds.refund(payment.id(), new RefundRequest("ref-1", "30"));
        fx.gateway.refundsAlwaysReply(ScriptedGateway.transientFailure());
        ResponseEntity<RefundView> pending = refunds.refund(payment.id(), new RefundRequest("ref-2", "10.00"));

        RefundView view = created.getBody();
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals(new RefundView(view.id(), payment.id(), "30.00", "SUCCEEDED", "re_1", null, "2027-03-10T12:00:00Z",
                "2027-03-10T12:00:00Z", false), view);
        assertEquals(HttpStatus.OK, replay.getStatusCode());
        assertTrue(replay.getBody().replayed());
        assertEquals(HttpStatus.ACCEPTED, pending.getStatusCode());
        assertEquals(List.of(view, pending.getBody()), refunds.list(payment.id()));
        assertFalse(refunds.list(payment.id()).get(1).replayed());
    }

    @Test
    @DisplayName("AC-20: reconciliation returns the four counters")
    void reconciliationEndpoint() {
        ReconciliationController controller = new ReconciliationController(fx.reconciliation);

        assertEquals(new ReconciliationView(0, 0, 0, 0), controller.reconcile());
    }

    @Test
    @DisplayName("AC-17: the webhook endpoint passes the raw body and header on and returns eventId and outcome")
    void webhookEndpoint() {
        Payment pending = fx.pendingPayment("org-a");
        GatewayWebhookController controller = new GatewayWebhookController(fx.webhookService);
        byte[] body = WebhookSigner.json(WebhookSigner.succeeded("evt_1", pending.id(), "ch_9"));

        assertEquals(new WebhookAckView("evt_1", "APPLIED"), controller.receive(body, WebhookSigner.header(body)));
        BillingException missingBody = assertThrows(BillingException.class,
                () -> controller.receive(null, WebhookSigner.header(new byte[0])));
        assertEquals("body", missingBody.detail());
    }

    @Test
    @Tag("risk-infra-errors")
    @Tag("risk-contract")
    @DisplayName("AC-42: lock timeouts and lock failures are 409 CONCURRENT_MODIFICATION; signature refusals are 401")
    void mapsNewFailures() {
        ApiExceptionHandler handler = new ApiExceptionHandler();

        ResponseEntity<ErrorView> conflict = handler.handleTransientDatabaseFailure();
        ResponseEntity<ErrorView> unauthorized = handler.handleBilling(BillingException.unauthorized("INVALID_SIGNATURE", "v1"));

        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals(new ErrorView("CONCURRENT_MODIFICATION", "transaction"), conflict.getBody());
        assertEquals(HttpStatus.UNAUTHORIZED, unauthorized.getStatusCode());
        assertEquals(new ErrorView("INVALID_SIGNATURE", "v1"), unauthorized.getBody());
        assertTrue(HandlerProbe.handles(CannotAcquireLockException.class));
        assertTrue(HandlerProbe.handles(QueryTimeoutException.class));
        assertFalse(HandlerProbe.handles(IllegalStateException.class));
    }
}
