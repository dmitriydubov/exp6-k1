package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub;
import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class PaymentApiTest extends PaymentApiTestSupport {

    @Test
    @Tag("risk-atomicity")
    @Tag("risk-race")
    @Tag("risk-storage")
    @DisplayName("AC-1: a successful charge answers 201 SUCCEEDED, pays the invoice and writes outbox and audit")
    void successfulPayment() {
        OpenInvoice invoice = api.openInvoice("org-a");

        Reply reply = api.pay(invoice.id(), "pay-1");

        assertEquals(201, reply.status());
        String paymentId = reply.text("id");
        assertEquals(PaymentApi.JSON.readTree("{\"id\":\"" + paymentId + "\",\"invoiceId\":\"" + invoice.id() + "\","
                + "\"accountId\":\"" + invoice.accountId() + "\",\"amount\":\"120.50\",\"refundedAmount\":\"0.00\","
                + "\"status\":\"SUCCEEDED\",\"chargeId\":\"ch_1\",\"failureReason\":null,\"attempts\":1,"
                + "\"createdAt\":\"2027-03-10T12:00:00Z\",\"updatedAt\":\"2027-03-10T12:00:00Z\",\"replayed\":false}"),
                reply.json());
        List<GatewayStub.Request> charges = GATEWAY.requests(CHARGES);
        assertEquals(1, charges.size());
        assertEquals("application/json", charges.get(0).contentType());
        assertEquals(paymentId, charges.get(0).idempotencyKey());
        assertEquals(PaymentApi.JSON.readTree("{\"merchantReference\":\"" + paymentId + "\",\"amount\":\"120.50\","
                + "\"currency\":\"USD\",\"description\":\"Invoice " + invoice.id() + "\"}"),
                PaymentApi.JSON.readTree(charges.get(0).body()));
        Reply paid = api.get("/api/invoices/" + invoice.id());
        assertEquals("PAID", paid.text("status"));
        assertEquals("2027-03-10T12:00:00Z", paid.text("paidAt"));
        Map<String, Object> outbox = jdbc.sql("SELECT aggregate_type, aggregate_id, event_type, payload, created_at "
                + "FROM outbox_events").query().singleRow();
        assertEquals(List.of("INVOICE", invoice.id(), "INVOICE_PAID"),
                List.of(outbox.get("aggregate_type"), outbox.get("aggregate_id"), outbox.get("event_type")));
        assertEquals(PaymentApi.JSON.readTree("{\"invoiceId\":\"" + invoice.id() + "\",\"accountId\":\""
                + invoice.accountId() + "\",\"subscriptionId\":\"" + invoice.subscriptionId() + "\",\"paymentId\":\""
                + paymentId + "\",\"amount\":\"120.50\",\"paidAt\":\"2027-03-10T12:00:00Z\"}"),
                PaymentApi.JSON.readTree((String) outbox.get("payload")));
        assertEquals(T0, ((OffsetDateTime) outbox.get("created_at")).toInstant());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), auditTypes("INVOICE", invoice.id()));
    }

    @Test
    @DisplayName("AC-3: 201 PENDING from the gateway answers 202 and keeps the invoice OPEN without outbox or audit")
    void pendingCharge() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)));

        Reply reply = api.pay(invoice.id(), "pay-1");

        assertEquals(202, reply.status());
        assertEquals(List.of("PENDING", "ch_2", "1"), List.of(reply.text("status"), reply.text("chargeId"),
                reply.text("attempts")));
        assertNull(reply.text("failureReason"));
        assertEquals("OPEN", api.get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events"));
        assertEquals(List.of(), auditTypes("PAYMENT", reply.text("id")));
        assertEquals(List.of("INVOICE_ISSUED"), auditTypes("INVOICE", invoice.id()));
    }

    @Test
    @DisplayName("AC-4: a declined charge fails the payment, writes PAYMENT_FAILED, and a new key can still pay")
    void declinedCharge() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")));

        Reply declined = api.pay(invoice.id(), "pay-1");

        assertEquals(201, declined.status());
        assertEquals(List.of("FAILED", "DECLINED:insufficient_funds", "ch_3", "1"), List.of(declined.text("status"),
                declined.text("failureReason"), declined.text("chargeId"), declined.text("attempts")));
        Reply invoiceView = api.get("/api/invoices/" + invoice.id());
        assertEquals("OPEN", invoiceView.text("status"));
        assertNull(invoiceView.text("paidAt"));
        Map<String, Object> outbox = jdbc.sql("SELECT aggregate_type, aggregate_id, event_type, payload FROM outbox_events")
                .query().singleRow();
        assertEquals(List.of("PAYMENT", declined.text("id"), "PAYMENT_FAILED"),
                List.of(outbox.get("aggregate_type"), outbox.get("aggregate_id"), outbox.get("event_type")));
        assertEquals(PaymentApi.JSON.readTree("{\"paymentId\":\"" + declined.text("id") + "\",\"invoiceId\":\""
                + invoice.id() + "\",\"reason\":\"DECLINED:insufficient_funds\"}"),
                PaymentApi.JSON.readTree((String) outbox.get("payload")));

        Reply second = api.pay(invoice.id(), "pay-2");

        assertEquals(201, second.status());
        assertEquals("SUCCEEDED", second.text("status"));
    }

    @Test
    @DisplayName("AC-5: 422 from the gateway is one call and a FAILED payment with GATEWAY_REJECTED:422")
    void rejectedCharge() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.answerAlways(CHARGES, Answer.status(422));

        Reply reply = api.pay(invoice.id(), "pay-1");

        assertEquals(201, reply.status());
        assertEquals(List.of("FAILED", "GATEWAY_REJECTED:422", "1"),
                List.of(reply.text("status"), reply.text("failureReason"), reply.text("attempts")));
        assertEquals(1, GATEWAY.requests(CHARGES).size());
        assertTrue(jdbc.sql("SELECT payload FROM outbox_events WHERE event_type = 'PAYMENT_FAILED'").query(String.class)
                .single().contains("\"reason\":\"GATEWAY_REJECTED:422\""));
        assertEquals("OPEN", api.get("/api/invoices/" + invoice.id()).text("status"));
    }

    @Test
    @Tag("risk-replay")
    @DisplayName("AC-10: a repeated key answers 200 with the stored payment and calls nothing, also for a PAID invoice")
    void replay() {
        OpenInvoice invoice = api.openInvoice("org-a");
        Reply first = api.pay(invoice.id(), "pay-1");
        int audit = api.count("SELECT COUNT(*) FROM audit_events");

        Reply replay = api.pay(invoice.id(), " pay-1 ");

        assertEquals(200, replay.status());
        assertEquals(first.text("id"), replay.text("id"));
        assertEquals("SUCCEEDED", replay.text("status"));
        assertTrue(replay.json().get("replayed").asBoolean());
        assertEquals(1, GATEWAY.requests(CHARGES).size());
        assertEquals(1, api.count("SELECT COUNT(*) FROM outbox_events"));
        assertEquals(audit, api.count("SELECT COUNT(*) FROM audit_events"));
    }

    @Test
    @Tag("risk-storage")
    @Tag("risk-state")
    @DisplayName("AC-11: validation, unknown invoice, closed invoice and payment in progress are refused in that order")
    void refusals() {
        OpenInvoice invoice = api.openInvoice("org-a");

        assertTrue(api.pay("bad%20id", "pay-1").is(400, "VALIDATION", "invoiceId"));
        assertTrue(api.post("/api/invoices/bad%20id/payments", "{}").is(400, "VALIDATION", "invoiceId"));
        assertTrue(api.pay(invoice.id(), "k".repeat(65)).is(400, "VALIDATION", "idempotencyKey"));
        assertTrue(api.pay(invoice.id(), "bad key").is(400, "VALIDATION", "idempotencyKey"));
        assertTrue(api.post("/api/invoices/" + invoice.id() + "/payments", "{\"idempotencyKey\":null}")
                .is(400, "VALIDATION", "idempotencyKey"));
        assertTrue(api.post("/api/invoices/" + invoice.id() + "/payments", "not json").is(400, "VALIDATION", "body"));
        assertTrue(api.pay("unknown-1", "bad key").is(400, "VALIDATION", "idempotencyKey"));
        assertTrue(api.pay("unknown-1", "pay-1").is(404, "NOT_FOUND", "unknown-1"));
        assertTrue(GATEWAY.requests().isEmpty());
        assertEquals(0, api.count("SELECT COUNT(*) FROM payments"));

        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)));
        Reply pending = api.pay(invoice.id(), "k".repeat(64));
        assertEquals(202, pending.status());
        assertTrue(api.pay(invoice.id(), "pay-2").is(409, "PAYMENT_IN_PROGRESS", pending.text("id")));

        OpenInvoice paid = api.openInvoice("org-b");
        api.post("/api/invoices/" + paid.id() + "/pay", "");
        assertTrue(api.pay(paid.id(), "pay-1").is(422, "INVOICE_NOT_OPEN", "PAID"));
        OpenInvoice voided = api.openInvoice("org-c");
        api.post("/api/invoices/" + voided.id() + "/void", "");
        assertTrue(api.pay(voided.id(), "pay-1").is(422, "INVOICE_NOT_OPEN", "VOID"));
        assertEquals(1, GATEWAY.requests().size());
        assertEquals(1, api.count("SELECT COUNT(*) FROM payments"));
    }

    @Test
    @Tag("risk-order")
    @DisplayName("AC-12: payments are read by id and listed per invoice in creation order with equal timestamps")
    void readsPayments() {
        OpenInvoice invoice = api.openInvoice("org-a");
        OpenInvoice empty = api.openInvoice("org-b");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")));
        Reply failed = api.pay(invoice.id(), "pay-1");
        Reply succeeded = api.pay(invoice.id(), "pay-2");

        Reply one = api.get("/api/payments/" + succeeded.text("id"));
        Reply list = api.get("/api/invoices/" + invoice.id() + "/payments");

        assertEquals(200, one.status());
        assertEquals(withReplayed(succeeded.json(), false), one.json());
        assertEquals(2, list.json().size());
        assertEquals(withReplayed(failed.json(), false), list.json().get(0));
        assertEquals(withReplayed(succeeded.json(), false), list.json().get(1));
        assertEquals(0, api.get("/api/invoices/" + empty.id() + "/payments").json().size());
        assertTrue(api.get("/api/payments/unknown-1").is(404, "NOT_FOUND", "unknown-1"));
        assertTrue(api.get("/api/invoices/unknown-1/payments").is(404, "NOT_FOUND", "unknown-1"));
        assertTrue(api.get("/api/payments/bad%20id").is(400, "VALIDATION", "paymentId"));
        assertTrue(api.get("/api/invoices/bad%20id/payments").is(400, "VALIDATION", "invoiceId"));
    }

    @Test
    @Tag("risk-contract")
    @Tag("risk-state")
    @DisplayName("AC-13: manual pay and void are 409 PAYMENT_IN_PROGRESS while a payment is PENDING, unchanged otherwise")
    void manualOperations() {
        OpenInvoice pendingInvoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)));
        String pendingId = api.pay(pendingInvoice.id(), "pay-1").text("id");

        assertTrue(api.post("/api/invoices/" + pendingInvoice.id() + "/pay", "")
                .is(409, "PAYMENT_IN_PROGRESS", pendingId));
        assertTrue(api.post("/api/invoices/" + pendingInvoice.id() + "/void", "")
                .is(409, "PAYMENT_IN_PROGRESS", pendingId));
        assertEquals("OPEN", api.get("/api/invoices/" + pendingInvoice.id()).text("status"));

        OpenInvoice plain = api.openInvoice("org-b");
        clock.set(T0.plusSeconds(90));
        Reply paid = api.post("/api/invoices/" + plain.id() + "/pay", "");
        assertEquals(200, paid.status());
        assertEquals(List.of("PAID", "2027-03-10T12:01:30Z"), List.of(paid.text("status"), paid.text("paidAt")));
        assertTrue(api.post("/api/invoices/" + plain.id() + "/pay", "").is(422, "INVOICE_NOT_OPEN", "PAID"));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events"));

        OpenInvoice failedOnly = api.openInvoice("org-c");
        GATEWAY.enqueue(CHARGES, Answer.status(422));
        api.pay(failedOnly.id(), "pay-1");
        Reply voided = api.post("/api/invoices/" + failedOnly.id() + "/void", "");
        assertEquals(List.of(200, "VOID"), List.of(voided.status(), voided.text("status")));
    }

    @Test
    @Tag("risk-contract")
    @DisplayName("AC-34: endpoints of plans, accounts, subscriptions, usage and invoices keep their paths, fields and codes")
    void existingEndpointsUnchanged() {
        OpenInvoice invoice = api.openInvoice("org-a");

        Reply plan = api.get("/api/plans/PAY_M");
        assertEquals(List.of("code", "name", "tier", "cycle", "basePrice", "includedUnits", "overageUnitPrice", "active"),
                fieldNames(plan.json()));
        Reply invoiceView = api.get("/api/invoices/" + invoice.id());
        assertEquals(List.of("id", "subscriptionId", "accountId", "kind", "periodStart", "periodEnd", "lines", "subtotal",
                "total", "status", "issuedAt", "paidAt"), fieldNames(invoiceView.json()));
        assertEquals("120.50", invoiceView.text("total"));
        Reply usage = api.post("/api/subscriptions/" + invoice.subscriptionId() + "/usage",
                "{\"idempotencyKey\":\"u-1\",\"metric\":\"API\",\"units\":5,\"recordedAt\":\"2027-03-05T00:00:00Z\"}");
        assertEquals(201, usage.status());
        assertTrue(api.post("/api/plans", "{broken").is(400, "VALIDATION", "body"));
        assertTrue(api.get("/api/invoices/unknown-1").is(404, "NOT_FOUND", "unknown-1"));
        assertTrue(api.post("/api/invoices/unknown-1/pay", "").is(404, "NOT_FOUND", "unknown-1"));
        Reply voided = api.post("/api/invoices/" + invoice.id() + "/void", "");
        assertEquals(List.of(200, "VOID"), List.of(voided.status(), voided.text("status")));
        assertTrue(api.post("/api/invoices/" + invoice.id() + "/void", "").is(422, "INVOICE_NOT_OPEN", "VOID"));
        assertTrue(api.post("/api/invoices/" + invoice.id() + "/pay", "").is(422, "INVOICE_NOT_OPEN", "VOID"));
        assertFalse(api.get("/api/audit-events?entityType=INVOICE&entityId=" + invoice.id()).json().isEmpty());
    }

    private List<String> auditTypes(String entityType, String entityId) {
        Reply reply = api.get("/api/audit-events?entityType=" + entityType + "&entityId=" + entityId);
        return reply.json().valueStream().map(event -> event.get("eventType").asString()).toList();
    }

    private static List<String> fieldNames(JsonNode node) {
        return node.propertyNames().stream().toList();
    }

    private static JsonNode withReplayed(JsonNode payment, boolean replayed) {
        ObjectNode copy = (ObjectNode) payment.deepCopy();
        copy.put("replayed", replayed);
        return copy;
    }
}
