package com.example.billing.application;

import com.example.billing.adapter.web.JacksonWebhookPayloadReader;
import com.example.billing.domain.Account;
import com.example.billing.domain.AuditEvent;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.Money;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * Payment services over in-memory ports and a scripted gateway; the clock stands at T0 = 2027-03-10T12:00:00Z.
 */
public final class PaymentTestFixture {

    public static final Instant T0 = Instant.parse("2027-03-10T12:00:00Z");
    public static final String SECRET = "local-dev-secret";
    public static final RetrySettings DEFAULT_RETRY = new RetrySettings(3, Duration.ofMillis(200));

    public final BillingTestFixture billing = new BillingTestFixture();
    public final SwitchableInvoiceRepository invoices = new SwitchableInvoiceRepository(billing.invoices);
    public final InMemoryPaymentRepository payments = new InMemoryPaymentRepository();
    public final InMemoryRefundRepository refunds = new InMemoryRefundRepository();
    public final InMemoryOutbox outbox = new InMemoryOutbox();
    public final InMemoryGatewayEvents gatewayEvents = new InMemoryGatewayEvents();
    public final ScriptedGateway gateway = new ScriptedGateway();
    public final RecordingPause pause = new RecordingPause();
    public final PaymentJournal journal = new PaymentJournal(outbox, billing.auditService, billing.ids, billing.clock);
    public final PaymentSettlement paymentSettlement = new PaymentSettlement(invoices,
            new PendingTransition<>(payments::findById, payments::updateIfPending), journal, billing.clock);
    public final RefundSettlement refundSettlement = new RefundSettlement(payments,
            new PendingTransition<>(refunds::findById, refunds::updateIfPending), journal, billing.clock);
    public final InvoiceService invoiceService = new InvoiceService(invoices, payments, billing.subscriptions,
            billing.accountService, billing.planService, billing.usageService, billing.auditService, billing.ids,
            billing.clock);
    public final ReconciliationService reconciliation = new ReconciliationService(
            StuckRecordReconciliation.ofPayments(payments, gateway, paymentSettlement),
            StuckRecordReconciliation.ofRefunds(refunds, gateway, refundSettlement),
            Duration.ofMinutes(15), billing.clock);
    public final PaymentQueries queries = new PaymentQueries(invoiceService, payments, refunds);
    public final WebhookService webhookService = new WebhookService(
            new WebhookSignatureVerifier(SECRET, Duration.ofMinutes(5), billing.clock),
            new JacksonWebhookPayloadReader(JsonMapper.builder().build()),
            new WebhookProcessing(gatewayEvents, payments, paymentSettlement),
            billing.clock);
    public final PaymentService paymentService;
    public final RefundService refundService;

    public PaymentTestFixture() {
        this(DEFAULT_RETRY);
    }

    public PaymentTestFixture(RetrySettings retrySettings) {
        GatewayRetry retry = new GatewayRetry(retrySettings, pause);
        PaymentOpening opening = new PaymentOpening(invoices, payments, billing.ids, billing.clock);
        paymentService = new PaymentService(opening, paymentSettlement, gateway, retry);
        RefundOpening refundOpening = new RefundOpening(payments, refunds, billing.ids, billing.clock);
        refundService = new RefundService(refundOpening, refundSettlement, gateway, retry);
    }

    /**
     * Organization {@code externalRef} subscribed to PAY_M x 2 from 2027-03-01: an OPEN invoice with total 120.50.
     */
    public Invoice openInvoice(String externalRef) {
        if (billing.plans.findByCode("PAY_M").isEmpty()) {
            billing.planService.create(new CreatePlanCommand("PAY_M", "Pay monthly", "GROWTH", "MONTHLY", "60.25", 100L,
                    "0.10"));
        }
        Account account = billing.accountService.create(new CreateAccountCommand(externalRef, "Org " + externalRef));
        return billing.subscriptionService.create(
                new CreateSubscriptionCommand(account.id(), "PAY_M", 2, "2027-03-01")).initialInvoice();
    }

    public PaymentResult pay(String invoiceId, String idempotencyKey) {
        return paymentService.pay(invoiceId, idempotencyKey);
    }

    public Payment succeededPayment(String externalRef) {
        return pay(openInvoice(externalRef).id(), "pay-1").payment();
    }

    public Payment pendingPayment(String externalRef) {
        gateway.chargeRepliesWith(ScriptedGateway.reply(GatewayOutcome.PENDING, "ch_2", null, 201));
        Payment payment = pay(openInvoice(externalRef).id(), "pay-1").payment();
        if (payment.status() != PaymentStatus.PENDING) {
            throw new IllegalStateException("payment is not pending: " + payment.status());
        }
        return payment;
    }

    public RefundResult refund(String paymentId, String idempotencyKey, String amount) {
        return refundService.refund(paymentId, idempotencyKey, amount);
    }

    public Invoice invoice(String id) {
        return billing.invoices.findById(id).orElseThrow();
    }

    public Payment payment(String id) {
        return payments.findById(id).orElseThrow();
    }

    public List<AuditEvent> audit(String entityType, String entityId) {
        return billing.auditEvents.findByEntity(entityType, entityId);
    }

    public List<OutboxEvent> outboxEvents(String eventType) {
        return outbox.events().stream().filter(event -> event.eventType().equals(eventType)).toList();
    }

    public void setNow(Instant now) {
        billing.setNow(now);
    }

    public static Money money(String amount) {
        return Money.parse(amount);
    }
}
