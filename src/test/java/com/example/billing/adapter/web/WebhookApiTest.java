package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import com.example.billing.application.WebhookSigner;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class WebhookApiTest extends PaymentApiTestSupport {

    private static final String SECRET = "local-dev-secret";

    @Test
    @Tag("risk-time")
    @Tag("risk-input-cost")
    @DisplayName("AC-14: malformed, stale and wrong signatures are 401 and leave no trace; the valid delivery then applies")
    void refusesBadSignatures() {
        String paymentId = pendingPayment();
        byte[] body = WebhookSigner.json(WebhookSigner.succeeded("evt_1", paymentId, "ch_9"));
        String v1 = WebhookSigner.hmac(SECRET, WebhookSigner.T0_SECONDS, body);
        for (String header : new String[] {null, "garbage", "t=abc,v1=" + v1, "v1=" + v1 + ",t=1804680000",
                "t=1804680000", "t=1804680000,v1=", "t=1804680000, v1=" + v1}) {
            assertTrue(api.webhook(body, header).is(401, "INVALID_SIGNATURE", "Gateway-Signature"), header);
        }
        for (long stale : new long[] {1_804_679_699L, 1_804_680_301L, 999_999_999_999_999_999L}) {
            assertTrue(api.webhook(body, WebhookSigner.header(SECRET, stale, body)).is(401, "STALE_SIGNATURE", "t"));
        }
        assertTrue(api.webhook(body, "t=1804679000,v1=" + v1).is(401, "STALE_SIGNATURE", "t"));
        byte[] tampered = WebhookSigner.json(WebhookSigner.succeeded("evt_1", paymentId, "ch_8"));
        assertTrue(api.webhook(body, WebhookSigner.header("other-secret", WebhookSigner.T0_SECONDS, body))
                .is(401, "INVALID_SIGNATURE", "v1"));
        assertTrue(api.webhook(tampered, WebhookSigner.header(body)).is(401, "INVALID_SIGNATURE", "v1"));
        assertTrue(api.webhook(body, "t=1804680000,v1=" + v1.toUpperCase(Locale.ROOT)).is(401, "INVALID_SIGNATURE", "v1"));
        assertTrue(api.webhook("not json".getBytes(StandardCharsets.UTF_8), null)
                .is(401, "INVALID_SIGNATURE", "Gateway-Signature"));
        Reply longHeader = api.webhook(body, "t=1804680000,v1=" + "a".repeat(3984));
        assertTrue(longHeader.is(401, "INVALID_SIGNATURE", "Gateway-Signature"));
        assertTrue(longHeader.elapsed().compareTo(Duration.ofSeconds(1)) < 0);
        assertEquals(List.of("PENDING", "0"), List.of(paymentStatus(paymentId), String.valueOf(acceptedEvents())));

        assertEquals("APPLIED", api.webhook(body, WebhookSigner.header(body)).text("outcome"));
    }

    @Test
    @Tag("risk-time")
    @DisplayName("AC-14: timestamps exactly five minutes from the clock are accepted")
    void acceptsWindowEdges() {
        String first = pendingPayment();
        byte[] early = WebhookSigner.json(WebhookSigner.succeeded("evt_1", first, "ch_9"));
        byte[] late = WebhookSigner.json(WebhookSigner.succeeded("evt_2", "unknown-1", "ch_9"));

        assertEquals("APPLIED", api.webhook(early, WebhookSigner.header(SECRET, 1_804_679_700L, early)).text("outcome"));
        assertEquals("UNKNOWN_PAYMENT",
                api.webhook(late, WebhookSigner.header(SECRET, 1_804_680_300L, late)).text("outcome"));
    }

    @Test
    @DisplayName("AC-15: the raw body is signed as sent: reformatted JSON signed as is applies, a compact signature does not")
    void signsRawBytes() {
        String paymentId = pendingPayment();
        String spaced = "{\n  \"type\" : \"charge.succeeded\",\n  \"eventId\" : \"evt_1\",\n  \"merchantReference\" : \""
                + paymentId + "\",\n  \"chargeId\" : \"ch_9\",\n  \"occurredAt\" : \"2027-03-10T11:59:00Z\"\n}";
        byte[] raw = spaced.getBytes(StandardCharsets.UTF_8);
        byte[] compact = WebhookSigner.json(WebhookSigner.succeeded("evt_1", paymentId, "ch_9"));

        assertTrue(api.webhook(raw, WebhookSigner.header(compact)).is(401, "INVALID_SIGNATURE", "v1"));
        Reply applied = api.webhook(raw, WebhookSigner.header(raw));

        assertEquals(200, applied.status());
        assertEquals("APPLIED", applied.text("outcome"));
        assertEquals("SUCCEEDED", paymentStatus(paymentId));
    }

    @Test
    @Tag("risk-storage")
    @Tag("risk-input-cost")
    @DisplayName("AC-16: an unreadable body and missing or invalid fields are 400 with the field name; nothing is stored")
    void refusesInvalidBodies() {
        String paymentId = pendingPayment();
        for (String raw : new String[] {"not json", "[]", ""}) {
            byte[] body = raw.getBytes(StandardCharsets.UTF_8);
            assertTrue(api.webhook(body, WebhookSigner.header(body)).is(400, "VALIDATION", "body"), raw);
        }
        Map<String, Object[]> invalid = Map.of(
                "eventId", new Object[] {"e".repeat(201), "eventId"},
                "type", new Object[] {"charge.refunded", "type"},
                "chargeId", new Object[] {"", "chargeId"},
                "merchantReference", new Object[] {null, "merchantReference"},
                "occurredAt", new Object[] {"2027-03-10", "occurredAt"});
        invalid.forEach((field, value) -> {
            Map<String, Object> fields = WebhookSigner.succeeded("evt_1", paymentId, "ch_9");
            fields.put(field, value[0]);
            assertTrue(api.webhook(fields).is(400, "VALIDATION", (String) value[1]), field);
        });
        Map<String, Object> longDate = WebhookSigner.succeeded("evt_1", paymentId, "ch_9");
        longDate.put("occurredAt", "9".repeat(10_000));
        Reply refused = api.webhook(longDate);
        assertTrue(refused.is(400, "VALIDATION", "occurredAt"));
        assertTrue(refused.elapsed().compareTo(Duration.ofSeconds(1)) < 0);
        assertEquals(0, acceptedEvents());

        Map<String, Object> withoutDeclineCode = WebhookSigner.succeeded("evt_1", paymentId, "ch_9");
        withoutDeclineCode.remove("declineCode");
        assertEquals("APPLIED", api.webhook(withoutDeclineCode).text("outcome"));
    }

    @Test
    @Tag("risk-time")
    @DisplayName("AC-17: charge.succeeded pays the invoice at occurredAt; charge.declined fails another pending payment")
    void appliesChargeEvents() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)));
        String paymentId = api.pay(invoice.id(), "pay-1").text("id");

        Reply applied = api.webhook(WebhookSigner.succeeded("evt_1", paymentId, "ch_9"));

        assertEquals(PaymentApi.JSON.readTree("{\"eventId\":\"evt_1\",\"outcome\":\"APPLIED\"}"), applied.json());
        Reply payment = api.get("/api/payments/" + paymentId);
        assertEquals(List.of("SUCCEEDED", "ch_9", "2027-03-10T12:00:00Z"),
                List.of(payment.text("status"), payment.text("chargeId"), payment.text("updatedAt")));
        Reply paid = api.get("/api/invoices/" + invoice.id());
        assertEquals(List.of("PAID", "2027-03-10T11:59:00Z"), List.of(paid.text("status"), paid.text("paidAt")));
        assertTrue(jdbc.sql("SELECT payload FROM outbox_events WHERE event_type = 'INVOICE_PAID'").query(String.class)
                .single().contains("\"paidAt\":\"2027-03-10T11:59:00Z\""));
        assertEquals(1, api.count("SELECT COUNT(*) FROM audit_events WHERE event_type = 'PAYMENT_SUCCEEDED'"));
        assertEquals(1, api.count("SELECT COUNT(*) FROM audit_events WHERE event_type = 'INVOICE_PAID'"));

        String declinedId = pendingPayment();
        Reply declined = api.webhook(WebhookSigner.declined("evt_2", declinedId, "card_declined"));

        assertEquals("APPLIED", declined.text("outcome"));
        Reply failed = api.get("/api/payments/" + declinedId);
        assertEquals(List.of("FAILED", "DECLINED:card_declined", "ch_9"),
                List.of(failed.text("status"), failed.text("failureReason"), failed.text("chargeId")));
        assertEquals("OPEN", api.get("/api/invoices/" + failed.text("invoiceId")).text("status"));
        assertEquals(1, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'PAYMENT_FAILED'"));
    }

    @Test
    @Tag("risk-replay")
    @Tag("risk-state")
    @DisplayName("AC-18: a repeated event is DUPLICATE, unknown payments and closed payments are recorded and then DUPLICATE")
    void repeatedEvents() {
        String paymentId = pendingPayment();
        Map<String, Object> first = WebhookSigner.succeeded("evt_1", paymentId, "ch_9");
        api.webhook(first);
        Reply before = api.get("/api/payments/" + paymentId);
        int outbox = api.count("SELECT COUNT(*) FROM outbox_events");
        int audit = api.count("SELECT COUNT(*) FROM audit_events");

        assertEquals("DUPLICATE", api.webhook(first).text("outcome"));
        Map<String, Object> unknown = WebhookSigner.succeeded("evt_2", "unknown-1", "ch_9");
        assertEquals("UNKNOWN_PAYMENT", api.webhook(unknown).text("outcome"));
        assertEquals("DUPLICATE", api.webhook(unknown).text("outcome"));
        Map<String, Object> late = WebhookSigner.declined("evt_3", paymentId, "card_declined");
        assertEquals("ALREADY_FINAL", api.webhook(late).text("outcome"));
        assertEquals("DUPLICATE", api.webhook(late).text("outcome"));

        assertEquals(before.json(), api.get("/api/payments/" + paymentId).json());
        assertEquals(outbox, api.count("SELECT COUNT(*) FROM outbox_events"));
        assertEquals(audit, api.count("SELECT COUNT(*) FROM audit_events"));
        assertEquals(3, acceptedEvents());
    }

    private String pendingPayment() {
        OpenInvoice invoice = api.openInvoice("org-" + acceptedPayments());
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)));
        return api.pay(invoice.id(), "pay-1").text("id");
    }

    private String paymentStatus(String paymentId) {
        return api.get("/api/payments/" + paymentId).text("status");
    }

    private int acceptedEvents() {
        return api.count("SELECT COUNT(*) FROM payment_gateway_events");
    }

    private int acceptedPayments() {
        return api.count("SELECT COUNT(*) FROM payments");
    }
}
