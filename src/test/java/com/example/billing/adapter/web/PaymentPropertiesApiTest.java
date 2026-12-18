package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.Reply;
import com.example.billing.application.WebhookSigner;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@Tag("risk-time")
@TestPropertySource(properties = {
        "billing.gateway.max-attempts=1",
        "billing.gateway.signature-tolerance=PT1M",
        "billing.gateway.read-timeout=PT0.3S"
})
class PaymentPropertiesApiTest extends PaymentApiTestSupport {

    @Test
    @DisplayName("AC-33: application.properties holds the gateway, payment and outbox defaults and the secret placeholder")
    void defaults() throws IOException {
        List<String> lines;
        try (InputStream properties = getClass().getResourceAsStream("/application.properties")) {
            lines = new String(properties.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }

        assertTrue(lines.containsAll(List.of(
                "billing.gateway.base-url=http://localhost:8099",
                "billing.gateway.connect-timeout=PT1S",
                "billing.gateway.read-timeout=PT2S",
                "billing.gateway.max-attempts=3",
                "billing.gateway.initial-backoff=PT0.2S",
                "billing.gateway.currency=USD",
                "billing.gateway.webhook-secret=${BILLING_GATEWAY_WEBHOOK_SECRET:local-dev-secret}",
                "billing.gateway.signature-tolerance=PT5M",
                "billing.payments.stuck-after=PT15M",
                "billing.payments.reconcile-interval=PT1M",
                "billing.outbox.publish-interval=PT1S",
                "spring.sql.init.mode=never")), lines::toString);
    }

    @Test
    @DisplayName("AC-33: max-attempts 1 makes one call and a slow gateway is a transient failure after about 0.3 s")
    void overriddenRetryAndTimeout() {
        GATEWAY.answerAlways(CHARGES, Answer.of(201, chargeBody("ch_1", "SUCCEEDED", null)).after(Duration.ofSeconds(1)));

        Reply reply = api.pay(api.openInvoice("org-a").id(), "pay-1");

        assertEquals(List.of(202, "PENDING", "1"), List.of(reply.status(), reply.text("status"), reply.text("attempts")));
        assertEquals(1, GATEWAY.requests(CHARGES).size());
        assertTrue(reply.elapsed().compareTo(Duration.ofMillis(250)) > 0, reply.elapsed()::toString);
        assertTrue(reply.elapsed().compareTo(Duration.ofMillis(950)) < 0, reply.elapsed()::toString);
    }

    @Test
    @DisplayName("AC-33: with signature-tolerance PT1M a timestamp 61 seconds old is stale")
    void overriddenTolerance() {
        byte[] body = WebhookSigner.json(WebhookSigner.succeeded("evt_1", "unknown-1", "ch_9"));

        assertTrue(api.webhook(body, WebhookSigner.header("local-dev-secret", WebhookSigner.T0_SECONDS - 61, body))
                .is(401, "STALE_SIGNATURE", "t"));
        assertEquals("UNKNOWN_PAYMENT", api.webhook(body,
                WebhookSigner.header("local-dev-secret", WebhookSigner.T0_SECONDS - 60, body)).text("outcome"));
    }
}
