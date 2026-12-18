package com.example.billing.adapter.web;

import static com.example.billing.adapter.gateway.GatewayStub.CHARGES;
import static com.example.billing.adapter.gateway.GatewayStub.REFUNDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.example.billing.adapter.gateway.GatewayStub.Answer;
import com.example.billing.adapter.gateway.RestClientPaymentGateway;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = "billing.gateway.read-timeout=PT5S")
class PaymentInFlightApiTest extends PaymentApiTestSupport {

    @MockitoSpyBean
    RestClientPaymentGateway gateway;

    private final List<String> callsInTransaction = new CopyOnWriteArrayList<>();
    private final List<String> calls = new CopyOnWriteArrayList<>();

    @BeforeEach
    void recordTransactionStateOfGatewayCalls() {
        doAnswer(invocation -> record("charge", invocation)).when(gateway).charge(any());
        doAnswer(invocation -> record("refund", invocation)).when(gateway).refund(any());
        doAnswer(invocation -> record("chargeStatus", invocation)).when(gateway).chargeStatus(anyString());
        doAnswer(invocation -> record("refundStatus", invocation)).when(gateway).refundStatus(anyString());
    }

    @Test
    @Tag("risk-race")
    @Tag("risk-replay")
    @DisplayName("AC-9: while the first charge hangs, the payment is PENDING and pay, pay-2 and the replay are answered")
    void requestsDuringHangingCharge() throws Exception {
        OpenInvoice invoice = api.openInvoice("org-a");
        CountDownLatch release = GATEWAY.holdNext(CHARGES);
        CompletableFuture<Reply> first = CompletableFuture.supplyAsync(() -> api.pay(invoice.id(), "pay-1"));
        await().atMost(Duration.ofSeconds(5)).until(() -> GATEWAY.requests(CHARGES).size() == 1);

        Reply list = api.get("/api/invoices/" + invoice.id() + "/payments");
        JsonNode pending = list.json().get(0);
        Reply manual = api.post("/api/invoices/" + invoice.id() + "/pay", "");
        Reply other = api.pay(invoice.id(), "pay-2");
        Reply replay = api.pay(invoice.id(), "pay-1");

        assertFalse(first.isDone());
        assertEquals(1, list.json().size());
        assertEquals(List.of("PENDING", "0"), List.of(pending.get("status").asString(), pending.get("attempts").asString()));
        assertTrue(pending.get("chargeId").isNull());
        String paymentId = pending.get("id").asString();
        assertTrue(manual.is(409, "PAYMENT_IN_PROGRESS", paymentId));
        assertTrue(other.is(409, "PAYMENT_IN_PROGRESS", paymentId));
        assertEquals(200, replay.status());
        assertEquals(List.of(paymentId, "PENDING"), List.of(replay.text("id"), replay.text("status")));
        assertTrue(replay.json().get("replayed").asBoolean());
        assertEquals(1, GATEWAY.requests(CHARGES).size());

        release.countDown();
        Reply finished = first.get();

        assertEquals(201, finished.status());
        assertEquals("SUCCEEDED", finished.text("status"));
        assertEquals(List.of("charge"), calls);
        assertTrue(callsInTransaction.isEmpty());
    }

    @Test
    @Tag("risk-atomicity")
    @DisplayName("AC-35: charges, refunds and status queries of payment, refund and reconciliation run outside transactions")
    void gatewayCallsRunOutsideTransactions() {
        OpenInvoice stuck = api.openInvoice("org-a");
        GATEWAY.enqueue(CHARGES, Answer.status(503), Answer.status(503), Answer.status(503));
        assertEquals(202, api.pay(stuck.id(), "pay-1").status());
        OpenInvoice paid = api.openInvoice("org-b");
        String paymentId = api.pay(paid.id(), "pay-1").text("id");
        assertEquals(201, api.refund(paymentId, "ref-1", "30.00").status());
        GATEWAY.enqueue(REFUNDS, Answer.status(503), Answer.status(503), Answer.status(503));
        assertEquals(202, api.refund(paymentId, "ref-2", "10.00").status());
        clock.set(T0.plusSeconds(15 * 60));

        Reply report = api.reconcile();

        assertEquals(2, report.json().get("checked").asInt());
        assertEquals(List.of("charge", "refund", "chargeStatus", "refundStatus"), calls.stream().distinct().toList());
        assertEquals(10, calls.size());
        assertTrue(callsInTransaction.isEmpty(), callsInTransaction::toString);
        assertNull(report.text("error"));
    }

    private Object record(String operation, InvocationOnMock invocation) throws Throwable {
        calls.add(operation);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            callsInTransaction.add(operation);
        }
        return invocation.callRealMethod();
    }
}
