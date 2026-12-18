package com.example.billing.application;

import static com.example.billing.application.PaymentServiceTest.assertRefusal;
import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.ChargeEventType;
import com.example.billing.domain.GatewayChargeEvent;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class WebhookServiceTest {

    private static final Instant OCCURRED_AT = Instant.parse("2027-03-10T11:59:00Z");

    private final PaymentTestFixture fx = new PaymentTestFixture();

    @ParameterizedTest(name = "AC-16: body \"{0}\" -> 400 VALIDATION body")
    @ValueSource(strings = {"not json", "[]", "", "null", "\"text\"", "{\"eventId\":"})
    @DisplayName("AC-16: an unreadable body or one that is not a JSON object is refused as body")
    void refusesUnreadableBody(String body) {
        byte[] raw = body.getBytes(StandardCharsets.UTF_8);

        assertRefusal("VALIDATION", "body", () -> fx.webhookService.receive(raw, WebhookSigner.header(raw)));

        assertEquals(0, fx.gatewayEvents.size());
    }

    static Stream<Arguments> invalidFields() {
        return Stream.of(
                Arguments.of("eventId", null, "eventId"),
                Arguments.of("eventId", "", "eventId"),
                Arguments.of("eventId", "e".repeat(201), "eventId"),
                Arguments.of("type", null, "type"),
                Arguments.of("type", " ", "type"),
                Arguments.of("type", "charge.refunded", "type"),
                Arguments.of("type", "CHARGE_SUCCEEDED", "type"),
                Arguments.of("chargeId", null, "chargeId"),
                Arguments.of("chargeId", "   ", "chargeId"),
                Arguments.of("chargeId", "c".repeat(201), "chargeId"),
                Arguments.of("merchantReference", null, "merchantReference"),
                Arguments.of("merchantReference", "", "merchantReference"),
                Arguments.of("merchantReference", "m".repeat(201), "merchantReference"),
                Arguments.of("occurredAt", null, "occurredAt"),
                Arguments.of("occurredAt", "2027-03-10", "occurredAt"),
                Arguments.of("occurredAt", "9".repeat(10_000), "occurredAt"),
                Arguments.of("declineCode", "d".repeat(201), "declineCode")
        );
    }

    @ParameterizedTest(name = "AC-16: {0}={1} -> 400 VALIDATION {2}")
    @MethodSource("invalidFields")
    @Tag("risk-storage")
    @Tag("risk-input-cost")
    @DisplayName("AC-16: a missing, blank or invalid field is refused with its name and the event is not stored")
    void refusesInvalidField(String field, String value, String detail) {
        Payment pending = fx.pendingPayment("org-a");
        Map<String, Object> fields = WebhookSigner.succeeded("evt_1", pending.id(), "ch_9");
        fields.put(field, value);
        byte[] body = WebhookSigner.json(fields);

        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertRefusal("VALIDATION", detail,
                () -> fx.webhookService.receive(body, WebhookSigner.header(body))));

        assertEquals(0, fx.gatewayEvents.size());
        assertEquals(PaymentStatus.PENDING, fx.payment(pending.id()).status());
    }

    @Test
    @DisplayName("AC-16: the first missing field in the order eventId, type, chargeId, merchantReference, occurredAt wins")
    void reportsFirstMissingField() {
        String[] order = {"eventId", "type", "chargeId", "merchantReference", "occurredAt"};
        for (int first = 0; first < order.length; first++) {
            Map<String, Object> fields = WebhookSigner.succeeded("evt_1", "pay-1", "ch_9");
            for (int index = first; index < order.length; index++) {
                fields.remove(order[index]);
            }
            byte[] body = WebhookSigner.json(fields);
            assertRefusal("VALIDATION", order[first], () -> fx.webhookService.receive(body, WebhookSigner.header(body)));
        }
    }

    @Test
    @DisplayName("AC-16: a missing or null declineCode and unknown fields are accepted")
    void acceptsMissingDeclineCode() {
        Payment pending = fx.pendingPayment("org-a");
        Map<String, Object> fields = WebhookSigner.declined("evt_1", pending.id(), null);
        fields.remove("declineCode");
        fields.put("extra", Map.of("nested", 1));
        byte[] body = WebhookSigner.json(fields);

        WebhookAck ack = fx.webhookService.receive(body, WebhookSigner.header(body));

        assertEquals(new WebhookAck("evt_1", WebhookOutcome.APPLIED), ack);
        assertEquals("DECLINED:", fx.payment(pending.id()).failureReason());
    }

    @Test
    @DisplayName("AC-16: the signature is checked before the body: no header and a non-JSON body is 401")
    void signatureBeforeBody() {
        byte[] body = "not json".getBytes(StandardCharsets.UTF_8);

        assertRefusal("INVALID_SIGNATURE", "Gateway-Signature", () -> fx.webhookService.receive(body, null));
    }

    @Test
    @Tag("risk-time")
    @DisplayName("AC-17: charge.succeeded pays the invoice at occurredAt with the event's charge id")
    void succeededEventPaysInvoice() {
        Payment pending = fx.pendingPayment("org-a");
        byte[] body = WebhookSigner.json(WebhookSigner.succeeded("evt_1", pending.id(), "ch_9"));
        fx.setNow(T0.plusSeconds(1));

        WebhookAck ack = fx.webhookService.receive(body, WebhookSigner.header(body));

        assertEquals(new WebhookAck("evt_1", WebhookOutcome.APPLIED), ack);
        Payment paid = fx.payment(pending.id());
        assertEquals(PaymentStatus.SUCCEEDED, paid.status());
        assertEquals("ch_9", paid.chargeId());
        assertEquals(T0.plusSeconds(1), paid.updatedAt());
        assertEquals(1, paid.attempts());
        Invoice invoice = fx.invoice(pending.invoiceId());
        assertEquals(InvoiceStatus.PAID, invoice.status());
        assertEquals(OCCURRED_AT, invoice.paidAt());
        OutboxEvent event = fx.outboxEvents("INVOICE_PAID").get(0);
        assertEquals("2027-03-10T11:59:00Z", event.payload().get("paidAt"));
        assertEquals(T0.plusSeconds(1), event.createdAt());
        assertEquals("PAYMENT_SUCCEEDED", fx.audit("PAYMENT", pending.id()).get(0).eventType());
        assertEquals("INVOICE_PAID", fx.audit("INVOICE", pending.invoiceId()).get(1).eventType());
        assertEquals(new GatewayChargeEvent("evt_1", ChargeEventType.CHARGE_SUCCEEDED, "ch_9", pending.id(), OCCURRED_AT,
                null), fx.gatewayEvents.find("evt_1").orElseThrow());
        assertEquals(T0.plusSeconds(1), fx.gatewayEvents.receivedAt("evt_1").orElseThrow());
    }

    @Test
    @DisplayName("AC-17: charge.declined fails the payment with DECLINED:<code> and keeps the invoice OPEN")
    void declinedEventFailsPayment() {
        Payment pending = fx.pendingPayment("org-a");
        byte[] body = WebhookSigner.json(WebhookSigner.declined("evt_2", " " + pending.id() + " ", " card_declined "));

        WebhookAck ack = fx.webhookService.receive(body, WebhookSigner.header(body));

        assertEquals(new WebhookAck("evt_2", WebhookOutcome.APPLIED), ack);
        Payment failed = fx.payment(pending.id());
        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("DECLINED:card_declined", failed.failureReason());
        assertEquals("ch_9", failed.chargeId());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(pending.invoiceId()).status());
        assertEquals("DECLINED:card_declined", fx.outboxEvents("PAYMENT_FAILED").get(0).payload().get("reason"));
    }

    @Test
    @Tag("risk-replay")
    @Tag("risk-state")
    @DisplayName("AC-18: repeated, unknown-payment and already-final events change nothing and repeat as DUPLICATE")
    void repeatedAndIrrelevantEvents() {
        Payment pending = fx.pendingPayment("org-a");
        byte[] first = WebhookSigner.json(WebhookSigner.succeeded("evt_1", pending.id(), "ch_9"));
        fx.webhookService.receive(first, WebhookSigner.header(first));
        Payment paid = fx.payment(pending.id());
        List<OutboxEvent> outbox = fx.outbox.events();
        int audit = fx.audit("PAYMENT", pending.id()).size();

        assertEquals(WebhookOutcome.DUPLICATE, receive(first));
        byte[] unknown = WebhookSigner.json(WebhookSigner.succeeded("evt_2", "unknown-1", "ch_9"));
        assertEquals(WebhookOutcome.UNKNOWN_PAYMENT, receive(unknown));
        assertEquals(WebhookOutcome.DUPLICATE, receive(unknown));
        byte[] late = WebhookSigner.json(WebhookSigner.declined("evt_3", pending.id(), "card_declined"));
        assertEquals(WebhookOutcome.ALREADY_FINAL, receive(late));
        assertEquals(WebhookOutcome.DUPLICATE, receive(late));

        assertEquals(paid, fx.payment(pending.id()));
        assertEquals(outbox, fx.outbox.events());
        assertEquals(audit, fx.audit("PAYMENT", pending.id()).size());
        assertEquals(3, fx.gatewayEvents.size());
    }

    private WebhookOutcome receive(byte[] body) {
        return fx.webhookService.receive(body, WebhookSigner.header(body)).outcome();
    }
}
