package com.example.billing.config;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub;
import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.gateway.RestClientPaymentGateway;
import com.example.billing.application.ChargeOrder;
import com.example.billing.application.GatewayCall;
import com.example.billing.application.GatewayOutcome;
import com.example.billing.domain.Money;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("risk-infra-errors")
@Tag("risk-time")
class GatewayClientConfigurationTest {

    private static final GatewayStub STUB = GatewayStub.start();
    private static final ChargeOrder ORDER = new ChargeOrder("pay-1", "inv-1", Money.parse("120.50"));

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    @Test
    @DisplayName("AC-33: the gateway client takes base URL, currency and read timeout from billing.gateway properties")
    void wiresTimeoutsAndCurrency() {
        GatewayProperties properties = new GatewayProperties(STUB.baseUrl(), Duration.ofSeconds(1), Duration.ofMillis(300),
                2, Duration.ofMillis(10), "EUR", "local-dev-secret", Duration.ofMinutes(5));
        GatewayClientConfiguration configuration = new GatewayClientConfiguration();
        RestClientPaymentGateway gateway = configuration.paymentGateway(properties, JsonMapper.builder().build());
        STUB.answerAlways(CHARGES, Answer.of(201, chargeBody("ch_1", "SUCCEEDED", null)).after(Duration.ofSeconds(1)));

        long started = System.nanoTime();
        GatewayCall call = configuration.gatewayRetry(properties).call(() -> gateway.charge(ORDER));
        long elapsed = Duration.ofNanos(System.nanoTime() - started).toMillis();

        assertEquals(GatewayOutcome.TRANSIENT, call.reply().outcome());
        assertEquals(2, call.attempts());
        assertTrue(elapsed >= 600 && elapsed < 1800, "elapsed " + elapsed);
        assertTrue(STUB.requests(CHARGES).get(0).body().contains("\"currency\":\"EUR\""));
    }

    @Test
    @DisplayName("AC-41: the text form of the gateway properties leaves the webhook secret out")
    void propertiesHideSecret() {
        GatewayProperties properties = new GatewayProperties("http://localhost:8099", Duration.ofSeconds(1),
                Duration.ofSeconds(2), 3, Duration.ofMillis(200), "USD", "top-secret-value", Duration.ofMinutes(5));

        assertFalse(properties.toString().contains("top-secret-value"));
        assertTrue(properties.toString().contains("baseUrl=http://localhost:8099"));
    }
}
