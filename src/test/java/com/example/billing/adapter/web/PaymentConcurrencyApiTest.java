package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.CHARGE_STATUS;
import static com.example.billing.adapter.gateway.GatewayStub.REFUNDS;
import static com.example.billing.adapter.gateway.GatewayStub.chargeBody;
import static com.example.billing.adapter.gateway.GatewayStub.refundBody;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import com.example.billing.application.WebhookSigner;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-race")
@Tag("risk-replay")
class PaymentConcurrencyApiTest extends PaymentApiTestSupport {

    private static final int THREADS = 10;

    @Test
    @DisplayName("AC-19: ten identical deliveries apply once; ten different events apply once and the rest are ALREADY_FINAL")
    void parallelWebhooks() throws Exception {
        String identical = pendingPayment("org-a");
        Map<String, Object> event = WebhookSigner.succeeded("evt_1", identical, "ch_9");
        List<Reply> same = concurrently(THREADS, index -> api.webhook(event));

        assertEquals(Map.of("APPLIED", 1L, "DUPLICATE", 9L), outcomes(same));

        String distinct = pendingPayment("org-b");
        List<Reply> different = concurrently(THREADS,
                index -> api.webhook(WebhookSigner.succeeded("evt-d-" + index, distinct, "ch_9")));

        assertEquals(Map.of("APPLIED", 1L, "ALREADY_FINAL", 9L), outcomes(different));
        for (String paymentId : List.of(identical, distinct)) {
            assertPaidOnce(paymentId);
        }
    }

    @Test
    @DisplayName("AC-19: a webhook and a reconciliation of the same payment at the same time change it once")
    void webhookRacesReconciliation() throws Exception {
        for (int run = 0; run < 5; run++) {
            clock.set(T0);
            String paymentId = pendingPayment("org-r" + run);
            clock.set(T0.plusSeconds(15 * 60));
            GATEWAY.answerAlways(CHARGE_STATUS, Answer.of(200, chargeBody("ch_7", "SUCCEEDED", null)));
            byte[] body = WebhookSigner.json(WebhookSigner.succeeded("evt-r-" + run, paymentId, "ch_9"));
            String signature = WebhookSigner.header("local-dev-secret", WebhookSigner.T0_SECONDS + 15 * 60, body);

            List<Reply> replies = concurrently(2, index -> index == 0 ? api.webhook(body, signature) : api.reconcile());

            assertNoServerErrors(replies);
            int webhookApplied = "APPLIED".equals(replies.get(0).text("outcome")) ? 1 : 0;
            int reconciled = replies.get(1).json().get("succeeded").asInt();
            assertEquals(1, webhookApplied + reconciled, replies.toString());
            assertPaidOnce(paymentId);
        }
    }

    @Test
    @Tag("risk-money")
    @DisplayName("AC-28: ten parallel refunds of 20.00 leave six SUCCEEDED, four refused, and never exceed the payment")
    void parallelRefunds() throws Exception {
        String paymentId = api.pay(api.openInvoice("org-a").id(), "pay-1").text("id");
        GATEWAY.answerAlways(REFUNDS, Answer.of(201, refundBody("re_1", "SUCCEEDED")).after(Duration.ofMillis(100)));
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicReference<BigDecimal> peak = new AtomicReference<>(BigDecimal.ZERO);
        Thread monitor = new Thread(() -> {
            while (running.get()) {
                peak.accumulateAndGet(reservedAmount(paymentId), BigDecimal::max);
            }
        });
        monitor.start();

        List<Reply> replies = concurrently(THREADS, index -> api.refund(paymentId, "ref-" + index, "20.00"));
        running.set(false);
        monitor.join();

        assertNoServerErrors(replies);
        assertEquals(6, replies.stream().filter(reply -> reply.status() == 201).count());
        assertEquals(4, replies.stream().filter(reply -> reply.is(422, "REFUND_EXCEEDS_PAYMENT", "0.50")).count());
        Reply payment = api.get("/api/payments/" + paymentId);
        assertEquals(List.of("120.00", "PARTIALLY_REFUNDED"), List.of(payment.text("refundedAmount"), payment.text("status")));
        assertEquals(0, new BigDecimal("120.00").compareTo(sumRefunds(paymentId, "'SUCCEEDED'")));
        assertTrue(peak.get().compareTo(new BigDecimal("120.50")) <= 0, peak.get()::toString);
    }

    @Test
    @DisplayName("AC-28: ten identical refund requests create one refund and one gateway call; the rest are replays")
    void parallelIdenticalRefunds() throws Exception {
        String paymentId = api.pay(api.openInvoice("org-a").id(), "pay-1").text("id");
        GATEWAY.answerAlways(REFUNDS, Answer.of(201, refundBody("re_1", "SUCCEEDED")).after(Duration.ofMillis(100)));

        List<Reply> replies = concurrently(THREADS, index -> api.refund(paymentId, "ref-x", "20.00"));

        assertNoServerErrors(replies);
        assertEquals(1, api.count("SELECT COUNT(*) FROM refunds"));
        assertEquals(1, GATEWAY.requests(REFUNDS).size());
        assertEquals(1, replies.stream().filter(reply -> reply.status() == 201).count());
        assertEquals(9, replies.stream().filter(reply -> reply.status() == 200
                && reply.json().get("replayed").asBoolean()).count());
    }

    @Test
    @DisplayName("AC-29: ten payments with different keys make one payment and one call; ten identical ones are replays")
    void parallelPayments() throws Exception {
        GATEWAY.answerAlways(CHARGES, Answer.of(201, chargeBody("ch_1", "SUCCEEDED", null)).after(Duration.ofMillis(200)));
        OpenInvoice different = api.openInvoice("org-a");

        List<Reply> distinct = concurrently(THREADS, index -> api.pay(different.id(), "pay-" + index));

        assertNoServerErrors(distinct);
        assertEquals(1, distinct.stream().filter(reply -> reply.status() == 201).count());
        assertEquals(THREADS - 1, distinct.stream().filter(reply -> reply.status() == 409
                && "PAYMENT_IN_PROGRESS".equals(reply.text("error")) || reply.is(422, "INVOICE_NOT_OPEN", "PAID")).count());
        assertEquals(1, api.count("SELECT COUNT(*) FROM payments WHERE invoice_id = ?", different.id()));
        assertEquals(1, chargesFor(different.id()));

        OpenInvoice same = api.openInvoice("org-b");
        List<Reply> identical = concurrently(THREADS, index -> api.pay(same.id(), "pay-1"));

        assertNoServerErrors(identical);
        assertEquals(1, api.count("SELECT COUNT(*) FROM payments WHERE invoice_id = ?", same.id()));
        assertEquals(1, chargesFor(same.id()));
        assertEquals(1, identical.stream().filter(reply -> reply.status() == 201).count());
        assertEquals(9, identical.stream().filter(reply -> reply.status() == 200
                && reply.json().get("replayed").asBoolean()).count());
    }

    @Test
    @Tag("risk-state")
    @DisplayName("AC-29: a payment racing manual pay or void: exactly one operation wins, twenty times each")
    void paymentRacesManualOperations() throws Exception {
        GATEWAY.answerAlways(CHARGES, Answer.of(201, chargeBody("ch_1", "SUCCEEDED", null)).after(Duration.ofMillis(200)));
        for (String manual : List.of("pay", "void")) {
            for (int run = 0; run < 20; run++) {
                OpenInvoice invoice = api.openInvoice("org-" + manual + run);
                List<Reply> replies = concurrently(2, index -> index == 0
                        ? api.pay(invoice.id(), "pay-1")
                        : api.post("/api/invoices/" + invoice.id() + "/" + manual, ""));

                assertNoServerErrors(replies);
                assertOneWinner(invoice, replies.get(0), replies.get(1));
            }
        }
    }

    private void assertOneWinner(OpenInvoice invoice, Reply payment, Reply manual) {
        if (payment.status() == 201) {
            assertTrue(manual.status() == 409 || manual.status() == 422, manual.toString());
            assertEquals(1, chargesFor(invoice.id()));
            assertEquals(1, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'INVOICE_PAID' "
                    + "AND aggregate_id = ?", invoice.id()));
            return;
        }
        assertEquals(200, manual.status(), manual.toString());
        assertEquals(422, payment.status(), payment.toString());
        assertEquals("INVOICE_NOT_OPEN", payment.text("error"));
        assertEquals(0, chargesFor(invoice.id()));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?", invoice.id()));
    }

    private String pendingPayment(String externalRef) {
        OpenInvoice invoice = api.openInvoice(externalRef);
        GATEWAY.enqueue(CHARGES, Answer.of(201, chargeBody("ch_2", "PENDING", null)));
        return api.pay(invoice.id(), "pay-1").text("id");
    }

    private void assertPaidOnce(String paymentId) {
        Reply payment = api.get("/api/payments/" + paymentId);
        assertEquals("SUCCEEDED", payment.text("status"));
        assertEquals(1, api.count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'INVOICE_PAID' "
                + "AND aggregate_id = ?", payment.text("invoiceId")));
        assertEquals(1, api.count("SELECT COUNT(*) FROM audit_events WHERE event_type = 'PAYMENT_SUCCEEDED' "
                + "AND entity_id = ?", paymentId));
    }

    private long chargesFor(String invoiceId) {
        return GATEWAY.requests(CHARGES).stream().filter(request -> request.body().contains("Invoice " + invoiceId))
                .count();
    }

    private BigDecimal reservedAmount(String paymentId) {
        return sumRefunds(paymentId, "'SUCCEEDED', 'PENDING'");
    }

    private BigDecimal sumRefunds(String paymentId, String statuses) {
        return jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM refunds WHERE payment_id = ? AND status IN (" + statuses + ")")
                .param(paymentId).query(BigDecimal.class).single();
    }

    private static Map<String, Long> outcomes(List<Reply> replies) {
        assertNoServerErrors(replies);
        return replies.stream().collect(Collectors.groupingBy(reply -> reply.text("outcome"), Collectors.counting()));
    }

    private static void assertNoServerErrors(List<Reply> replies) {
        Set<Integer> statuses = replies.stream().map(Reply::status).collect(Collectors.toSet());
        assertTrue(statuses.stream().allMatch(status -> status < 500), statuses::toString);
    }

    private static List<Reply> concurrently(int threads, IntFunction<Reply> request) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Reply>> futures = new ArrayList<>();
            for (int index = 0; index < threads; index++) {
                int number = index;
                futures.add(pool.submit(() -> awaitThen(start, () -> request.apply(number))));
            }
            start.countDown();
            List<Reply> replies = new ArrayList<>();
            for (Future<Reply> future : futures) {
                replies.add(future.get());
            }
            return replies;
        } finally {
            pool.shutdownNow();
        }
    }

    private static Reply awaitThen(CountDownLatch start, Supplier<Reply> request) throws InterruptedException {
        start.await();
        return request.get();
    }
}
