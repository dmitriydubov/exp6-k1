package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.example.billing.adapter.gateway.GatewayStub;
import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@Tag("risk-infra-errors")
@TestPropertySource(properties = "billing.gateway.read-timeout=PT0.3S")
class PaymentRetryApiTest extends PaymentApiTestSupport {

    @Test
    @DisplayName("AC-6: 503, then 429, then 201 SUCCEEDED makes three calls with one key and body and answers 201")
    void retriesTransientStatuses() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.status(503), Answer.status(429));

        Reply reply = api.pay(invoice.id(), "pay-1");

        assertEquals(201, reply.status());
        assertEquals(List.of("SUCCEEDED", "3"), List.of(reply.text("status"), reply.text("attempts")));
        assertSameRequests(GATEWAY.requests(CHARGES), 3, reply.text("id"));
    }

    @Test
    @DisplayName("AC-6: a first answer slower than read-timeout is retried; the second call succeeds with two attempts")
    void retriesReadTimeout() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_1", "SUCCEEDED", null)).after(Duration.ofSeconds(1)));

        Reply reply = api.pay(invoice.id(), "pay-1");

        assertEquals(201, reply.status());
        assertEquals(List.of("SUCCEEDED", "2"), List.of(reply.text("status"), reply.text("attempts")));
        assertSameRequests(GATEWAY.requests(CHARGES), 2, reply.text("id"));
    }

    @Test
    @DisplayName("AC-7: a gateway answering 503 every time gets max-attempts calls and the payment stays PENDING")
    void exhaustedRetries() {
        OpenInvoice invoice = api.openInvoice("org-a");
        GATEWAY.answerAlways(CHARGES, Answer.status(503));

        Reply reply = api.pay(invoice.id(), "pay-1");

        assertEquals(202, reply.status());
        assertEquals(List.of("PENDING", "3"), List.of(reply.text("status"), reply.text("attempts")));
        assertNull(reply.text("chargeId"));
        assertNull(reply.text("failureReason"));
        assertEquals(3, GATEWAY.requests(CHARGES).size());
        assertEquals("OPEN", api.get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events"));
    }

    private static void assertSameRequests(List<GatewayStub.Request> requests, int calls, String paymentId) {
        assertEquals(calls, requests.size());
        requests.forEach(request -> {
            assertEquals(paymentId, request.idempotencyKey());
            assertEquals(requests.get(0).body(), request.body());
        });
    }
}
