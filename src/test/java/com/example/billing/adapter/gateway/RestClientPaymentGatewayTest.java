package com.example.billing.adapter.gateway;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.REFUNDS;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.application.ChargeOrder;
import com.example.billing.application.GatewayOutcome;
import com.example.billing.application.GatewayReply;
import com.example.billing.application.RefundOrder;
import com.example.billing.domain.Money;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("risk-infra-errors")
class RestClientPaymentGatewayTest {

    private static final GatewayStub STUB = GatewayStub.start();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ChargeOrder ORDER = new ChargeOrder("pay-1", "inv-1", Money.parse("120.50"));
    private static final RefundOrder REFUND = new RefundOrder("ref-1", "ch_1", Money.parse("30.00"));

    private final RestClientPaymentGateway gateway = gateway(STUB.baseUrl(), "USD", Duration.ofMillis(300));

    @BeforeEach
    void resetStub() {
        STUB.reset();
    }

    @AfterAll
    static void stopStub() {
        STUB.close();
    }

    static RestClientPaymentGateway gateway(String baseUrl, String currency, Duration readTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(readTimeout);
        RestClient client = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
        return new RestClientPaymentGateway(client, JSON, currency);
    }

    @Test
    @DisplayName("AC-1: the charge is a JSON POST with the payment id as Idempotency-Key and the invoice total")
    void sendsChargeRequest() {
        GatewayReply reply = gateway.charge(ORDER);

        assertEquals(new GatewayReply(GatewayOutcome.SUCCEEDED, "ch_1", null, 201), reply);
        GatewayStub.Request request = STUB.requests(CHARGES).get(0);
        assertEquals("application/json", request.contentType());
        assertEquals("pay-1", request.idempotencyKey());
        assertEquals(JSON.readTree("{\"merchantReference\":\"pay-1\",\"amount\":\"120.50\",\"currency\":\"USD\","
                + "\"description\":\"Invoice inv-1\"}"), JSON.readTree(request.body()));
    }

    @Test
    @DisplayName("AC-2: billing.gateway.currency EUR is sent as the charge currency")
    void sendsConfiguredCurrency() {
        gateway(STUB.baseUrl(), "EUR", Duration.ofMillis(300)).charge(ORDER);

        JsonNode body = JSON.readTree(STUB.requests(CHARGES).get(0).body());
        assertEquals("EUR", body.get("currency").asString());
    }

    @Test
    @DisplayName("AC-23: the refund is a JSON POST with the refund id as Idempotency-Key and merchant reference")
    void sendsRefundRequest() {
        GatewayReply reply = gateway.refund(REFUND);

        assertEquals(new GatewayReply(GatewayOutcome.SUCCEEDED, "re_1", null, 201), reply);
        GatewayStub.Request request = STUB.requests(REFUNDS).get(0);
        assertEquals("ref-1", request.idempotencyKey());
        assertEquals("application/json", request.contentType());
        assertEquals(JSON.readTree("{\"chargeId\":\"ch_1\",\"merchantReference\":\"ref-1\",\"amount\":\"30.00\"}"),
                JSON.readTree(request.body()));
    }

    @Test
    @DisplayName("AC-38: 201 SUCCEEDED, PENDING and DECLINED are outcomes with the charge id and decline code")
    void classifiesChargeStatuses() {
        STUB.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)),
                Answer.of(201, chargeBody("ch_3", "DECLINED", "insufficient_funds")),
                Answer.of(201, chargeBody("ch_4", "SUCCEEDED", null)));

        assertEquals(new GatewayReply(GatewayOutcome.PENDING, "ch_2", null, 201), gateway.charge(ORDER));
        assertEquals(new GatewayReply(GatewayOutcome.FAILED, "ch_3", "insufficient_funds", 201), gateway.charge(ORDER));
        assertEquals(new GatewayReply(GatewayOutcome.SUCCEEDED, "ch_4", null, 201), gateway.charge(ORDER));
    }

    @ParameterizedTest(name = "AC-38: charge answered {0} is a refusal")
    @ValueSource(ints = {400, 409, 422})
    @DisplayName("AC-38: 400, 409 and 422 refuse the charge and the refund")
    void classifiesRefusals(int status) {
        STUB.answerAlways(CHARGES, Answer.status(status));
        STUB.answerAlways(REFUNDS, Answer.of(status, "{\"error\":\"bad\"}"));

        assertEquals(new GatewayReply(GatewayOutcome.REJECTED, null, null, status), gateway.charge(ORDER));
        assertEquals(new GatewayReply(GatewayOutcome.REJECTED, null, null, status), gateway.refund(REFUND));
    }

    @ParameterizedTest(name = "AC-38: charge answered {0} is transient")
    @ValueSource(ints = {200, 202, 301, 401, 403, 404, 429, 500, 502, 503, 504})
    @DisplayName("AC-38: any other status of a charge or refund is a transient failure")
    void classifiesOtherStatusesAsTransient(int status) {
        STUB.answerAlways(CHARGES, Answer.of(status, chargeBody("ch_1", "SUCCEEDED", null)));
        STUB.answerAlways(REFUNDS, Answer.of(status, refundBody("re_1", "SUCCEEDED")));

        assertEquals(new GatewayReply(GatewayOutcome.TRANSIENT, null, null, status), gateway.charge(ORDER));
        assertEquals(new GatewayReply(GatewayOutcome.TRANSIENT, null, null, status), gateway.refund(REFUND));
    }

    @ParameterizedTest(name = "AC-38: 201 charge body {0} is transient")
    @ValueSource(strings = {"", "not json", "[]", "null", "{\"chargeId\":\"ch_1\",\"status\":\"REFUNDED\"}",
            "{\"chargeId\":\"ch_1\"}", "{\"chargeId\":\"\",\"status\":\"SUCCEEDED\"}",
            "{\"chargeId\":\"  \",\"status\":\"SUCCEEDED\"}", "{\"status\":\"SUCCEEDED\"}"})
    @Tag("risk-storage")
    @DisplayName("AC-38: an unreadable body, an unknown status or a missing charge id is transient")
    void classifiesBadChargeBodies(String body) {
        STUB.answerAlways(CHARGES, Answer.of(201, body));

        assertEquals(GatewayOutcome.TRANSIENT, gateway.charge(ORDER).outcome());
    }

    @Test
    @Tag("risk-storage")
    @DisplayName("AC-38: a charge id or decline code longer than 200 characters is transient, 200 is accepted")
    void classifiesOverlongReferences() {
        STUB.enqueue(CHARGES, Answer.of(201, chargeBody("c".repeat(201), "SUCCEEDED", null)),
                Answer.of(201, chargeBody("ch_1", "DECLINED", "d".repeat(201))),
                Answer.of(201, chargeBody("c".repeat(200), "DECLINED", "d".repeat(200))));
        STUB.enqueue(REFUNDS, Answer.of(201, refundBody("r".repeat(201), "SUCCEEDED")),
                Answer.of(201, refundBody("r".repeat(200), "SUCCEEDED")));

        assertEquals(GatewayOutcome.TRANSIENT, gateway.charge(ORDER).outcome());
        assertEquals(GatewayOutcome.TRANSIENT, gateway.charge(ORDER).outcome());
        assertEquals(new GatewayReply(GatewayOutcome.FAILED, "c".repeat(200), "d".repeat(200), 201), gateway.charge(ORDER));
        assertEquals(GatewayOutcome.TRANSIENT, gateway.refund(REFUND).outcome());
        assertEquals(new GatewayReply(GatewayOutcome.SUCCEEDED, "r".repeat(200), null, 201), gateway.refund(REFUND));
    }

    @ParameterizedTest(name = "AC-38: 201 refund body {0} is transient")
    @ValueSource(strings = {"", "[]", "{\"refundId\":\"re_1\",\"status\":\"PENDING\"}", "{\"refundId\":\"\",\"status\":\"FAILED\"}",
            "{\"refundId\":\"re_1\"}"})
    @DisplayName("AC-38: a refund body that is unreadable, has an unknown status or no refund id is transient")
    void classifiesBadRefundBodies(String body) {
        STUB.answerAlways(REFUNDS, Answer.of(201, body));

        assertEquals(GatewayOutcome.TRANSIENT, gateway.refund(REFUND).outcome());
    }

    @Test
    @DisplayName("AC-38: refund status FAILED is an outcome with the refund id")
    void classifiesFailedRefund() {
        STUB.enqueue(REFUNDS, Answer.of(201, refundBody("re_2", "FAILED")));

        assertEquals(new GatewayReply(GatewayOutcome.FAILED, "re_2", null, 201), gateway.refund(REFUND));
    }

    @Test
    @DisplayName("AC-38: a response slower than the read timeout is a transient failure")
    void readTimeoutIsTransient() {
        STUB.answerAlways(CHARGES, Answer.of(201, chargeBody("ch_1", "SUCCEEDED", null)).after(Duration.ofSeconds(1)));
        STUB.answerAlways(REFUND_STATUS, Answer.of(200, refundBody("re_1", "SUCCEEDED")).after(Duration.ofSeconds(1)));

        long started = System.nanoTime();
        assertEquals(new GatewayReply(GatewayOutcome.TRANSIENT, null, null, 0), gateway.charge(ORDER));
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        assertTrue(elapsedMillis >= 250 && elapsedMillis < 900, "elapsed " + elapsedMillis);
        assertEquals(GatewayOutcome.TRANSIENT, gateway.refundStatus("ref-1").outcome());
    }

    @Test
    @DisplayName("AC-38: a refused connection is a transient failure for every operation")
    void refusedConnectionIsTransient() throws IOException {
        RestClientPaymentGateway closed = gateway("http://127.0.0.1:" + closedPort(), "USD", Duration.ofMillis(300));
        GatewayReply none = new GatewayReply(GatewayOutcome.TRANSIENT, null, null, 0);

        assertEquals(List.of(none, none, none, none), List.of(closed.charge(ORDER), closed.refund(REFUND),
                closed.chargeStatus("pay-1"), closed.refundStatus("ref-1")));
    }

    @Test
    @DisplayName("AC-38: status queries: 200 is the reported outcome, 404 is not found, other answers are unknown")
    void classifiesStatusQueries() {
        STUB.enqueue(CHARGE_STATUS, Answer.of(200, chargeBody("ch_7", "SUCCEEDED", null)), Answer.status(404),
                Answer.of(201, chargeBody("ch_7", "SUCCEEDED", null)), Answer.of(200, "not json"));
        STUB.enqueue(REFUND_STATUS, Answer.of(200, refundBody("re_7", "FAILED")), Answer.status(404),
                Answer.status(500), Answer.of(200, "{\"refundId\":\"re_7\",\"status\":\"DONE\"}"));

        assertEquals(new GatewayReply(GatewayOutcome.SUCCEEDED, "ch_7", null, 200), gateway.chargeStatus("pay-1"));
        assertEquals(new GatewayReply(GatewayOutcome.NOT_FOUND, null, null, 404), gateway.chargeStatus("pay-1"));
        assertEquals(new GatewayReply(GatewayOutcome.TRANSIENT, null, null, 201), gateway.chargeStatus("pay-1"));
        assertEquals(GatewayOutcome.TRANSIENT, gateway.chargeStatus("pay-1").outcome());
        assertEquals(new GatewayReply(GatewayOutcome.FAILED, "re_7", null, 200), gateway.refundStatus("ref-1"));
        assertEquals(new GatewayReply(GatewayOutcome.NOT_FOUND, null, null, 404), gateway.refundStatus("ref-1"));
        assertEquals(new GatewayReply(GatewayOutcome.TRANSIENT, null, null, 500), gateway.refundStatus("ref-1"));
        assertEquals(GatewayOutcome.TRANSIENT, gateway.refundStatus("ref-1").outcome());
        assertEquals("merchantReference=pay-1", STUB.requests(CHARGE_STATUS).get(0).query());
        assertEquals("merchantReference=ref-1", STUB.requests(REFUND_STATUS).get(0).query());
        assertEquals(8, STUB.requests().size());
    }

    static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }
}
