package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.REFUNDS;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import com.example.billing.application.AuditEventRepository;
import com.example.billing.application.WebhookSigner;
import com.example.billing.domain.AuditEvent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@Tag("risk-atomicity")
class PaymentRollbackApiTest extends PaymentApiTestSupport {

    @MockitoSpyBean
    AuditEventRepository auditEvents;

    private volatile String failingEventType = "";

    @BeforeEach
    void failSelectedAuditEvent() {
        failingEventType = "";
        doAnswer(invocation -> {
            AuditEvent event = invocation.getArgument(0);
            if (event.eventType().equals(failingEventType)) {
                throw new IllegalStateException("audit storage failure");
            }
            return invocation.callRealMethod();
        }).when(auditEvents).append(any());
    }

    @Test
    @DisplayName("AC-36: a failure on INVOICE_PAID after the gateway answer rolls the whole step back; reconciliation closes it")
    void rollsBackGatewayOutcome() {
        OpenInvoice invoice = api.openInvoice("org-a");
        failingEventType = "INVOICE_PAID";

        Reply failed = api.pay(invoice.id(), "pay-1");

        assertEquals(500, failed.status());
        String paymentId = jdbc.sql("SELECT id FROM payments").query(String.class).single();
        assertUnsettled(invoice, paymentId);
        assertReconciliationCloses(invoice, paymentId);
    }

    @Test
    @DisplayName("AC-36: a failure on INVOICE_PAID during a webhook keeps the event unaccepted; the same delivery then applies")
    void rollsBackWebhook() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)));
        String paymentId = api.pay(invoice.id(), "pay-1").text("id");
        Map<String, Object> event = WebhookSigner.succeeded("evt_1", paymentId, "ch_9");
        failingEventType = "INVOICE_PAID";

        assertEquals(500, api.webhook(event).status());

        assertUnsettled(invoice, paymentId);
        assertEquals(0, api.count("SELECT COUNT(*) FROM payment_gateway_events"));
        failingEventType = "";
        assertEquals("APPLIED", api.webhook(event).text("outcome"));
        assertEquals("PAID", api.get("/api/invoices/" + invoice.id()).text("status"));
    }

    @Test
    @DisplayName("AC-36: a failure on INVOICE_PAID during reconciliation rolls back; the next reconciliation closes the payment")
    void rollsBackReconciliation() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.status(503), Answer.status(503), Answer.status(503));
        String paymentId = api.pay(invoice.id(), "pay-1").text("id");
        clock.set(T0.plusSeconds(15 * 60));
        GATEWAY.answerAlways(CHARGE_STATUS, Answer.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
        failingEventType = "INVOICE_PAID";

        assertEquals(500, api.reconcile().status());

        assertUnsettled(invoice, paymentId);
        assertReconciliationCloses(invoice, paymentId);
    }

    @Test
    @DisplayName("AC-36: a failure on PAYMENT_REFUNDED keeps the refund PENDING and the balance; reconciliation closes it")
    void rollsBackRefund() {
        String paymentId = api.pay(api.openInvoice("org-a").id(), "pay-1").text("id");
        failingEventType = "PAYMENT_REFUNDED";

        assertEquals(500, api.refund(paymentId, "ref-1", "30.00").status());

        Map<String, Object> refund = jdbc.sql("SELECT id, status FROM refunds").query().singleRow();
        assertEquals("PENDING", refund.get("status"));
        assertEquals(List.of("0.00", "SUCCEEDED"), paymentBalance(paymentId));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'PAYMENT_REFUNDED'"));
        assertEquals(1, GATEWAY.requests(REFUNDS).size());

        failingEventType = "";
        clock.set(T0.plusSeconds(15 * 60));
        GATEWAY.answerAlways(REFUND_STATUS, Answer.of(200, refundBody("re_1", "SUCCEEDED")));
        assertEquals(1, api.reconcile().json().get("succeeded").asInt());
        assertEquals(List.of("30.00", "PARTIALLY_REFUNDED"), paymentBalance(paymentId));
        assertEquals(1, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'PAYMENT_REFUNDED'"));
    }

    private void assertUnsettled(OpenInvoice invoice, String paymentId) {
        assertEquals("PENDING", api.get("/api/payments/" + paymentId).text("status"));
        assertEquals("OPEN", api.get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events"));
        assertEquals(0, api.count("SELECT COUNT(*) FROM audit_events WHERE event_type IN ('PAYMENT_SUCCEEDED', 'INVOICE_PAID')"));
    }

    private void assertReconciliationCloses(OpenInvoice invoice, String paymentId) {
        failingEventType = "";
        clock.set(T0.plusSeconds(15 * 60));
        GATEWAY.answerAlways(CHARGE_STATUS, Answer.of(200, chargeBody("ch_7", "SUCCEEDED", null)));

        assertEquals(1, api.reconcile().json().get("succeeded").asInt());
        assertEquals("SUCCEEDED", api.get("/api/payments/" + paymentId).text("status"));
        assertEquals("PAID", api.get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(1, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'INVOICE_PAID'"));
    }

    private List<String> paymentBalance(String paymentId) {
        Reply payment = api.get("/api/payments/" + paymentId);
        return List.of(payment.text("refundedAmount"), payment.text("status"));
    }
}
