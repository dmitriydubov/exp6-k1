package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.REFUNDS;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub;
import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class RefundApiTest extends PaymentApiTestSupport {

    @Test
    @Tag("risk-money")
    @Tag("risk-atomicity")
    @Tag("risk-storage")
    @DisplayName("AC-23: refunds of 30.00 and 90.50 make the payment PARTIALLY_REFUNDED and then REFUNDED")
    void partialRefunds() {
        OpenInvoice invoice = api.openInvoice("org-a");
        String paymentId = api.pay(invoice.id(), "pay-1").text("id");

        Reply first = api.refund(paymentId, "ref-1", "30.00");

        assertEquals(201, first.status());
        String refundId = first.text("id");
        assertEquals(PaymentApi.JSON.readTree("{\"id\":\"" + refundId + "\",\"paymentId\":\"" + paymentId + "\","
                + "\"amount\":\"30.00\",\"status\":\"SUCCEEDED\",\"gatewayRefundId\":\"re_1\",\"failureReason\":null,"
                + "\"createdAt\":\"2027-03-10T12:00:00Z\",\"updatedAt\":\"2027-03-10T12:00:00Z\",\"replayed\":false}"),
                first.json());
        GatewayStub.Request request = GATEWAY.requests(REFUNDS).get(0);
        assertEquals(refundId, request.idempotencyKey());
        assertEquals(PaymentApi.JSON.readTree("{\"chargeId\":\"ch_1\",\"merchantReference\":\"" + refundId + "\","
                + "\"amount\":\"30.00\"}"), PaymentApi.JSON.readTree(request.body()));
        Reply partial = api.get("/api/payments/" + paymentId);
        assertEquals(List.of("30.00", "PARTIALLY_REFUNDED"), List.of(partial.text("refundedAmount"), partial.text("status")));
        Map<String, Object> outbox = jdbc.sql("SELECT aggregate_type, aggregate_id, payload FROM outbox_events "
                + "WHERE event_type = 'PAYMENT_REFUNDED'").query().singleRow();
        assertEquals(List.of("PAYMENT", paymentId), List.of(outbox.get("aggregate_type"), outbox.get("aggregate_id")));
        assertEquals(PaymentApi.JSON.readTree("{\"paymentId\":\"" + paymentId + "\",\"refundId\":\"" + refundId + "\","
                + "\"amount\":\"30.00\",\"refundedTotal\":\"30.00\"}"), PaymentApi.JSON.readTree((String) outbox.get("payload")));
        assertEquals(1, api.count("SELECT COUNT(*) FROM audit_events WHERE entity_type = 'PAYMENT' AND entity_id = ? "
                + "AND event_type = 'PAYMENT_REFUNDED'", paymentId));
        assertEquals("PAID", api.get("/api/invoices/" + invoice.id()).text("status"));

        assertEquals(201, api.refund(paymentId, "ref-2", "90.50").status());

        Reply refunded = api.get("/api/payments/" + paymentId);
        assertEquals(List.of("120.50", "REFUNDED"), List.of(refunded.text("refundedAmount"), refunded.text("status")));
        assertTrue(jdbc.sql("SELECT payload FROM outbox_events WHERE event_type = 'PAYMENT_REFUNDED' ORDER BY seq DESC "
                + "LIMIT 1").query(String.class).single().contains("\"refundedTotal\":\"120.50\""));
        assertTrue(api.refund(paymentId, "ref-3", "0.01").is(422, "PAYMENT_NOT_REFUNDABLE", "REFUNDED"));
    }

    @Test
    @Tag("risk-infra-errors")
    @DisplayName("AC-24: refund FAILED, refusals, a retried 503 and a gateway that keeps failing")
    void refundGatewayAnswers() {
        String paymentId = succeededPayment("org-a");
        GATEWAY.enqueue(REFUNDS, Answer.of(201, refundBody("re_2", "FAILED")));
        Reply failed = api.refund(paymentId, "ref-1", "30.00");
        assertEquals(List.of(201, "FAILED", "FAILED", "re_2"), List.of(failed.status(), failed.text("status"),
                failed.text("failureReason"), failed.text("gatewayRefundId")));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'PAYMENT_REFUNDED'"));

        GATEWAY.enqueue(REFUNDS, Answer.status(409));
        Reply rejected = api.refund(paymentId, "ref-2", "30.00");
        assertEquals(List.of(201, "FAILED", "GATEWAY_REJECTED:409"),
                List.of(rejected.status(), rejected.text("status"), rejected.text("failureReason")));
        assertEquals(2, GATEWAY.requests(REFUNDS).size());

        GATEWAY.enqueue(REFUNDS, Answer.status(503));
        Reply retried = api.refund(paymentId, "ref-3", "30.00");
        assertEquals(List.of(201, "SUCCEEDED"), List.of(retried.status(), retried.text("status")));
        List<GatewayStub.Request> retriedCalls = GATEWAY.requests(REFUNDS).subList(2, 4);
        assertEquals(retriedCalls.get(0).idempotencyKey(), retriedCalls.get(1).idempotencyKey());
        assertEquals(retried.text("id"), retriedCalls.get(1).idempotencyKey());

        GATEWAY.answerAlways(REFUNDS, Answer.status(503));
        Reply pending = api.refund(paymentId, "ref-4", "10.00");
        assertEquals(List.of(202, "PENDING"), List.of(pending.status(), pending.text("status")));
        assertEquals(7, GATEWAY.requests(REFUNDS).size());
        Reply payment = api.get("/api/payments/" + paymentId);
        assertEquals(List.of("30.00", "PARTIALLY_REFUNDED"), List.of(payment.text("refundedAmount"), payment.text("status")));
    }

    @Test
    @Tag("risk-replay")
    @DisplayName("AC-25: a repeated refund key with an equal amount is 200 replayed, another amount is 409, also after REFUNDED")
    void replaysRefund() {
        String paymentId = succeededPayment("org-a");
        Reply first = api.refund(paymentId, "ref-1", "30.00");

        Reply same = api.refund(paymentId, "ref-1", "30");

        assertEquals(200, same.status());
        assertEquals(first.text("id"), same.text("id"));
        assertTrue(same.json().get("replayed").asBoolean());
        assertTrue(api.refund(paymentId, "ref-1", "31.00").is(409, "IDEMPOTENCY_CONFLICT", "ref-1"));
        api.refund(paymentId, "ref-2", "90.50");
        Reply afterRefunded = api.refund(paymentId, "ref-1", "30.00");
        assertEquals(List.of(200, first.text("id")), List.of(afterRefunded.status(), afterRefunded.text("id")));
        assertEquals(2, GATEWAY.requests(REFUNDS).size());
    }

    @Test
    @Tag("risk-storage")
    @Tag("risk-input-cost")
    @Tag("risk-money")
    @Tag("risk-state")
    @DisplayName("AC-26: validation, unknown payment, payment status and remaining balance are refused in that order")
    void refusals() {
        String paymentId = succeededPayment("org-a");
        assertTrue(api.refund("bad%20id", "ref-1", "30.00").is(400, "VALIDATION", "paymentId"));
        assertTrue(api.refund(paymentId, "bad key", "30.00").is(400, "VALIDATION", "idempotencyKey"));
        for (String amount : new String[] {"0.00", "-1.00", "30.001", "abc", "1000000000000.00"}) {
            assertTrue(api.refund(paymentId, "ref-1", amount).is(400, "VALIDATION", "amount"), amount);
        }
        Reply huge = api.refund(paymentId, "ref-1", "1E+20000000");
        assertTrue(huge.is(400, "VALIDATION", "amount"));
        assertTrue(huge.elapsed().compareTo(Duration.ofSeconds(1)) < 0);
        assertTrue(api.post("/api/payments/" + paymentId + "/refunds", "{\"idempotencyKey\":\"ref-1\"}")
                .is(400, "VALIDATION", "amount"));
        assertTrue(api.refund("unknown-1", "ref-1", "30.00").is(404, "NOT_FOUND", "unknown-1"));
        assertTrue(GATEWAY.requests(REFUNDS).isEmpty());

        assertEquals(201, api.refund(paymentId, "ref-1", "30.00").status());
        GATEWAY.answerAlways(REFUNDS, Answer.status(503));
        assertEquals(202, api.refund(paymentId, "ref-2", "50.00").status());
        int calls = GATEWAY.requests(REFUNDS).size();
        assertTrue(api.refund(paymentId, "ref-3", "40.51").is(422, "REFUND_EXCEEDS_PAYMENT", "40.50"));
        assertEquals(calls, GATEWAY.requests(REFUNDS).size());
        assertEquals(2, api.count("SELECT COUNT(*) FROM refunds"));
        GATEWAY.answerAlways(REFUNDS, Answer.of(201, refundBody("re_3", "SUCCEEDED")));
        assertEquals(201, api.refund(paymentId, "ref-3", "40.50").status());

        OpenInvoice declinedInvoice = api.openInvoice("org-b");
        GATEWAY.enqueue(GatewayStub.CHARGES, Answer.status(422));
        String failedPayment = api.pay(declinedInvoice.id(), "pay-1").text("id");
        assertTrue(api.refund(failedPayment, "ref-1", "1.00").is(422, "PAYMENT_NOT_REFUNDABLE", "FAILED"));
    }

    @Test
    @Tag("risk-order")
    @DisplayName("AC-27: refunds are listed per payment in creation order; no refunds is [] and an unknown payment is 404")
    void listsRefunds() {
        String paymentId = succeededPayment("org-a");
        String untouched = succeededPayment("org-b");
        Reply first = api.refund(paymentId, "ref-1", "30.00");
        Reply second = api.refund(paymentId, "ref-2", "50.00");

        Reply list = api.get("/api/payments/" + paymentId + "/refunds");

        assertEquals(200, list.status());
        assertEquals(List.of(first.json(), second.json()), List.of(list.json().get(0), list.json().get(1)));
        assertEquals(2, list.json().size());
        list.json().valueStream().map(refund -> refund.get("replayed")).map(JsonNode::asBoolean)
                .forEach(replayed -> assertEquals(false, replayed));
        assertEquals(0, api.get("/api/payments/" + untouched + "/refunds").json().size());
        assertTrue(api.get("/api/payments/unknown-1/refunds").is(404, "NOT_FOUND", "unknown-1"));
        assertTrue(api.get("/api/payments/bad%20id/refunds").is(400, "VALIDATION", "paymentId"));
    }

    private String succeededPayment(String externalRef) {
        return api.pay(api.openInvoice(externalRef).id(), "pay-1").text("id");
    }
}
