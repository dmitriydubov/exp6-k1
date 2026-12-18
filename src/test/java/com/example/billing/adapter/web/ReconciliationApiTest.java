package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.REFUNDS;
import static com.example.billing.adapter.gateway.GatewayStub.REFUND_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.Reply;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import tools.jackson.databind.JsonNode;

@Tag("risk-time")
class ReconciliationApiTest extends PaymentApiTestSupport {

    @Autowired
    List<ScheduledTaskHolder> schedulers;

    private static final Instant THRESHOLD = Instant.parse("2027-03-10T12:15:00Z");

    @Test
    @Tag("risk-order")
    @DisplayName("AC-20: at 12:14:59 nothing is checked; at 12:15:00 SUCCEEDED pays the invoice at the clock time")
    void reconcilesSucceededPayment() {
        String paymentId = stuckPayment("org-a");
        clock.set(Instant.parse("2027-03-10T12:14:59Z"));

        assertEquals(counters(0, 0, 0, 0), api.reconcile().json().toString());
        assertTrue(GATEWAY.requests(CHARGE_STATUS).isEmpty());

        clock.set(THRESHOLD);
        GATEWAY.enqueue(CHARGE_STATUS, Answer.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
        Reply report = api.reconcile();

        assertEquals(200, report.status());
        assertEquals(counters(1, 1, 0, 0), report.json().toString());
        assertEquals("merchantReference=" + paymentId, GATEWAY.requests(CHARGE_STATUS).get(0).query());
        Reply payment = api.get("/api/payments/" + paymentId);
        assertEquals(List.of("SUCCEEDED", "ch_7"), List.of(payment.text("status"), payment.text("chargeId")));
        Reply invoice = api.get("/api/invoices/" + payment.text("invoiceId"));
        assertEquals(List.of("PAID", "2027-03-10T12:15:00Z"), List.of(invoice.text("status"), invoice.text("paidAt")));
        assertEquals(1, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'INVOICE_PAID'"));
        assertEquals(1, api.count("SELECT COUNT(*) FROM audit_events WHERE event_type = 'PAYMENT_SUCCEEDED'"));
        assertEquals(counters(0, 0, 0, 0), api.reconcile().json().toString());
    }

    @Test
    @DisplayName("AC-20: DECLINED and 404 fail payments, PENDING, 503 and a slow answer leave them unchanged with one call each")
    void reconcilesOtherAnswers() {
        String declined = stuckPayment("org-a");
        String missing = stuckPayment("org-b");
        String pending = stuckPayment("org-c");
        String unavailable = stuckPayment("org-d");
        String slow = stuckPayment("org-e");
        clock.set(THRESHOLD);
        GATEWAY.enqueue(CHARGE_STATUS, Answer.of(200, chargeBody("ch_8", "DECLINED", "card_declined")),
                Answer.status(404), Answer.of(200, chargeBody("ch_9", "PENDING", null)), Answer.status(503),
                Answer.of(200, chargeBody("ch_9", "SUCCEEDED", null)).after(Duration.ofMillis(2500)));

        Reply report = api.reconcile();

        assertEquals(counters(5, 0, 2, 3), report.json().toString());
        assertEquals(5, GATEWAY.requests(CHARGE_STATUS).size());
        assertEquals(List.of("FAILED", "DECLINED:card_declined"), statusAndReason(declined));
        assertEquals(List.of("FAILED", "NOT_CHARGED"), statusAndReason(missing));
        assertEquals("PENDING", statusAndReason(pending).get(0));
        assertEquals("PENDING", statusAndReason(unavailable).get(0));
        assertEquals("PENDING", statusAndReason(slow).get(0));
        assertEquals(2, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'PAYMENT_FAILED'"));
    }

    @Test
    @DisplayName("AC-21: a stuck refund is closed by its status query and counted together with a stuck payment")
    void reconcilesRefunds() {
        String paymentId = api.pay(api.openInvoice("org-a").id(), "pay-1").text("id");
        GATEWAY.answerAlways(REFUNDS, Answer.status(503));
        String refundId = api.refund(paymentId, "ref-1", "30.00").text("id");
        String failedId = api.refund(paymentId, "ref-2", "20.00").text("id");
        String missingId = api.refund(paymentId, "ref-3", "10.00").text("id");
        String unavailableId = api.refund(paymentId, "ref-4", "10.00").text("id");
        stuckPayment("org-b");
        clock.set(THRESHOLD);
        GATEWAY.enqueue(REFUND_STATUS, Answer.of(200, refundBody("re_7", "SUCCEEDED")),
                Answer.of(200, refundBody("re_8", "FAILED")), Answer.status(404), Answer.status(503));

        Reply report = api.reconcile();

        assertEquals(counters(5, 1, 2, 2), report.json().toString());
        Reply refunds = api.get("/api/payments/" + paymentId + "/refunds");
        assertEquals(List.of(refundId, "SUCCEEDED", "re_7"), refundState(refunds, 0));
        assertEquals(List.of(failedId, "FAILED", "re_8", "FAILED"), refundState(refunds, 1));
        assertEquals(Arrays.asList(missingId, "FAILED", null, "NOT_REFUNDED"), refundState(refunds, 2));
        assertEquals(Arrays.asList(unavailableId, "PENDING", null, null), refundState(refunds, 3));
        Reply payment = api.get("/api/payments/" + paymentId);
        assertEquals(List.of("30.00", "PARTIALLY_REFUNDED"), List.of(payment.text("refundedAmount"), payment.text("status")));
        assertTrue(jdbc.sql("SELECT payload FROM outbox_events WHERE event_type = 'PAYMENT_REFUNDED'").query(String.class)
                .single().contains("\"refundedTotal\":\"30.00\""));
    }

    @Test
    @DisplayName("AC-22: with reconcile-interval PT1H the background run is scheduled one interval after start, then every hour")
    void firstBackgroundRunWaitsOneInterval() {
        IntervalTask task = ScheduledJobs.task(schedulers, "ReconciliationJob.run");

        assertEquals(Duration.ofHours(1), task.getInitialDelayDuration());
        assertEquals(Duration.ofHours(1), task.getIntervalDuration());
        stuckPayment("org-a");
        clock.set(THRESHOLD.plusSeconds(60));
        assertTrue(GATEWAY.requests(CHARGE_STATUS).isEmpty());
    }

    private String stuckPayment(String externalRef) {
        clock.set(T0);
        GATEWAY.enqueue(CHARGES, Answer.status(503), Answer.status(503), Answer.status(503));
        return api.pay(api.openInvoice(externalRef).id(), "pay-1").text("id");
    }

    private List<String> statusAndReason(String paymentId) {
        Reply payment = api.get("/api/payments/" + paymentId);
        return Arrays.asList(payment.text("status"), payment.text("failureReason"));
    }

    private static List<String> refundState(Reply refunds, int index) {
        JsonNode refund = refunds.json().get(index);
        List<String> state = new ArrayList<>(Arrays.asList(refund.get("id").asString(),
                refund.get("status").asString(), text(refund.get("gatewayRefundId"))));
        if (index > 0) {
            state.add(text(refund.get("failureReason")));
        }
        return state;
    }

    private static String text(JsonNode node) {
        return node.isNull() ? null : node.asString();
    }

    private static String counters(int checked, int succeeded, int failed, int stillPending) {
        return "{\"checked\":" + checked + ",\"succeeded\":" + succeeded + ",\"failed\":" + failed
                + ",\"stillPending\":" + stillPending + "}";
    }
}
