package com.example.billing.config;

import com.example.billing.application.AuditService;
import com.example.billing.application.ChargeGateway;
import com.example.billing.application.GatewayRetry;
import com.example.billing.application.IdGenerator;
import com.example.billing.application.InvoiceRepository;
import com.example.billing.application.InvoiceService;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.PaymentJournal;
import com.example.billing.application.PaymentOpening;
import com.example.billing.application.PaymentQueries;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentService;
import com.example.billing.application.PaymentSettlement;
import com.example.billing.application.PendingTransition;
import com.example.billing.application.RefundRepository;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the payment orchestrator, payment reads and the transactional payment steps as separate beans.
 */
@Configuration
public class PaymentServiceConfiguration {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final IdGenerator ids;
    private final Clock clock;

    public PaymentServiceConfiguration(PaymentRepository payments, RefundRepository refunds, IdGenerator ids, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.ids = ids;
        this.clock = clock;
    }

    @Bean
    public PaymentJournal paymentJournal(OutboxRepository outbox, AuditService auditService) {
        return new PaymentJournal(outbox, auditService, ids, clock);
    }

    @Bean
    public PaymentOpening paymentOpening(InvoiceRepository invoices) {
        return new PaymentOpening(invoices, payments, ids, clock);
    }

    @Bean
    public PaymentSettlement paymentSettlement(InvoiceRepository invoices, PaymentJournal paymentJournal) {
        return new PaymentSettlement(invoices, new PendingTransition<>(payments::findById, payments::updateIfPending),
                paymentJournal, clock);
    }

    @Bean
    public PaymentService paymentService(
            PaymentOpening paymentOpening,
            PaymentSettlement paymentSettlement,
            ChargeGateway chargeGateway,
            GatewayRetry gatewayRetry
    ) {
        return new PaymentService(paymentOpening, paymentSettlement, chargeGateway, gatewayRetry);
    }

    @Bean
    public PaymentQueries paymentQueries(InvoiceService invoiceService) {
        return new PaymentQueries(invoiceService, payments, refunds);
    }
}
