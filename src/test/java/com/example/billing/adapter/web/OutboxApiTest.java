package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;

@ExtendWith(OutputCaptureExtension.class)
class OutboxApiTest extends PaymentApiTestSupport {

    private static final Pattern MONEY = Pattern.compile("\\d+\\.\\d{2}");

    @Autowired
    Environment environment;

    @Test
    @Tag("risk-order")
    @DisplayName("AC-30: the INVOICE_PAID event is published within five seconds at the clock time and logged")
    void publishesInvoicePaid(CapturedOutput output) {
        OpenInvoice invoice = api.openInvoice("org-a");
        api.pay(invoice.id(), "pay-1");
        String eventId = jdbc.sql("SELECT id FROM outbox_events WHERE event_type = 'INVOICE_PAID'").query(String.class).single();

        await().atMost(Duration.ofSeconds(5)).until(() -> api.count(
                "SELECT COUNT(*) FROM outbox_events WHERE id = ? AND published_at IS NOT NULL", eventId) == 1);

        OffsetDateTime publishedAt = jdbc.sql("SELECT published_at FROM outbox_events WHERE id = ?").param(eventId)
                .query(OffsetDateTime.class).single();
        assertEquals(T0, publishedAt.toInstant());
        await().atMost(Duration.ofSeconds(2)).until(() -> output.getOut().contains("outbox event id=" + eventId));
        assertTrue(output.getOut().contains("eventType=INVOICE_PAID aggregateType=INVOICE aggregateId=" + invoice.id()));
    }

    @Test
    @Tag("risk-storage")
    @DisplayName("AC-31: outbox_events has the agreed columns and every payload holds exactly the fields of its event")
    void outboxContract() {
        OpenInvoice paid = api.openInvoice("org-a");
        String paymentId = api.pay(paid.id(), "pay-1").text("id");
        OpenInvoice declined = api.openInvoice("org-b");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")));
        api.pay(declined.id(), "pay-1");
        api.refund(paymentId, "ref-1", "30.00");

        List<Map<String, Object>> columns = jdbc.sql("SELECT column_name, data_type, character_maximum_length, is_nullable "
                + "FROM information_schema.columns WHERE table_name = 'outbox_events' ORDER BY ordinal_position").query().listOfRows();

        assertEquals(List.of(
                List.of("id", "CHARACTER VARYING", 64L, "NO"),
                List.of("seq", "BIGINT", "", "NO"),
                List.of("aggregate_type", "CHARACTER VARYING", 64L, "NO"),
                List.of("aggregate_id", "CHARACTER VARYING", 64L, "NO"),
                List.of("event_type", "CHARACTER VARYING", 64L, "NO"),
                List.of("payload", "CHARACTER VARYING", 4000L, "NO"),
                List.of("created_at", "TIMESTAMP WITH TIME ZONE", "", "NO"),
                List.of("published_at", "TIMESTAMP WITH TIME ZONE", "", "YES")),
                columns.stream().map(OutboxApiTest::describe).toList());
        List<Map<String, Object>> events = jdbc.sql("SELECT seq, event_type, payload FROM outbox_events ORDER BY seq")
                .query().listOfRows();
        assertEquals(List.of("INVOICE_PAID", "PAYMENT_FAILED", "PAYMENT_REFUNDED"),
                events.stream().map(row -> row.get("event_type")).toList());
        assertTrue((Long) events.get(0).get("seq") < (Long) events.get(1).get("seq"));
        assertTrue((Long) events.get(1).get("seq") < (Long) events.get(2).get("seq"));
        JsonNode invoicePaid = payload(events.get(0));
        assertEquals(List.of("invoiceId", "accountId", "subscriptionId", "paymentId", "amount", "paidAt"),
                List.copyOf(invoicePaid.propertyNames()));
        assertTrue(MONEY.matcher(invoicePaid.get("amount").asString()).matches());
        assertEquals("2027-03-10T12:00:00Z", invoicePaid.get("paidAt").asString());
        assertEquals(List.of("paymentId", "invoiceId", "reason"), List.copyOf(payload(events.get(1)).propertyNames()));
        JsonNode refunded = payload(events.get(2));
        assertEquals(List.of("paymentId", "refundId", "amount", "refundedTotal"), List.copyOf(refunded.propertyNames()));
        assertEquals(List.of("30.00", "30.00"), List.of(refunded.get("amount").asString(),
                refunded.get("refundedTotal").asString()));
        events.forEach(event -> payload(event).valueStream().forEach(value -> assertTrue(value.isString())));
    }

    @Test
    @DisplayName("AC-32: Flyway applied versions 1 and 2, schema.sql is gone, V1 is the former schema and init scripts are off")
    void schemaMigrations() throws Exception {
        List<Map<String, Object>> history = jdbc.sql("SELECT version, success FROM flyway_schema_history "
                + "WHERE version IS NOT NULL ORDER BY installed_rank").query().listOfRows();

        assertEquals(List.of(List.of("1", true), List.of("2", true)),
                history.stream().map(row -> List.of(row.get("version"), row.get("success"))).toList());
        assertNull(getClass().getResource("/schema.sql"));
        byte[] baseline = getClass().getResourceAsStream("/db/migration/V1__baseline.sql").readAllBytes();
        assertEquals("3290521059f56dc874ea0d44d85027f6cd0d943bbb8fc932dd24be8bad0145e7",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(baseline)));
        assertEquals("never", environment.getProperty("spring.sql.init.mode"));
        assertEquals(0, api.count("SELECT COUNT(*) FROM payments"));
        assertTrue(new String(baseline, StandardCharsets.UTF_8).contains("CREATE TABLE IF NOT EXISTS audit_events"));
    }

    private static List<Object> describe(Map<String, Object> column) {
        Object length = column.get("character_maximum_length");
        String type = column.get("data_type").toString().toUpperCase(Locale.ROOT);
        return List.of(column.get("column_name"), type, length == null ? "" : length, column.get("is_nullable"));
    }

    private static JsonNode payload(Map<String, Object> event) {
        JsonNode payload = PaymentApi.JSON.readTree((String) event.get("payload"));
        assertTrue(payload.isObject());
        return payload;
    }
}
