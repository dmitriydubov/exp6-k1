package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

@Tag("risk-time")
@DirtiesContext
@TestPropertySource(properties = {
        "billing.payments.reconcile-interval=PT0.2S",
        "billing.payments.stuck-after=PT1M"
})
class ReconciliationScheduleApiTest extends PaymentApiTestSupport {

    @Autowired
    List<ScheduledTaskHolder> schedulers;

    @Test
    @DisplayName("AC-22: the background reconciliation closes a stuck payment without a call to /reconcile")
    void backgroundRunClosesStuckPayment() {
        IntervalTask task = ScheduledJobs.task(schedulers, "ReconciliationJob.run");
        assertEquals(List.of(Duration.ofMillis(200), Duration.ofMillis(200)),
                List.of(task.getInitialDelayDuration(), task.getIntervalDuration()));
        GATEWAY.enqueue(CHARGES, Answer.status(503), Answer.status(503), Answer.status(503));
        String paymentId = api.pay(api.openInvoice("org-a").id(), "pay-1").text("id");
        GATEWAY.answerAlways(CHARGE_STATUS, Answer.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
        clock.set(T0.plusSeconds(120));

        await().atMost(Duration.ofSeconds(5)).until(() -> "SUCCEEDED".equals(
                api.get("/api/payments/" + paymentId).text("status")));

        String invoiceId = api.get("/api/payments/" + paymentId).text("invoiceId");
        assertEquals("PAID", api.get("/api/invoices/" + invoiceId).text("status"));
    }
}
