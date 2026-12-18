package com.example.billing.config;

import com.example.billing.adapter.outbox.LoggingOutboxPublisher;
import com.example.billing.adapter.scheduling.OutboxPublicationJob;
import com.example.billing.adapter.scheduling.ReconciliationJob;
import com.example.billing.application.ChargeGateway;
import com.example.billing.application.OutboxRelay;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentSettlement;
import com.example.billing.application.ReconciliationService;
import com.example.billing.application.RefundGateway;
import com.example.billing.application.StuckRecordReconciliation;
import com.example.billing.application.RefundRepository;
import com.example.billing.application.RefundSettlement;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Wires reconciliation of pending operations and outbox publication with their scheduled jobs.
 */
@Configuration
@EnableScheduling
public class PaymentBackgroundConfiguration {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentSettlement paymentSettlement;
    private final RefundSettlement refundSettlement;
    private final Clock clock;

    public PaymentBackgroundConfiguration(
            PaymentRepository payments,
            RefundRepository refunds,
            PaymentSettlement paymentSettlement,
            RefundSettlement refundSettlement,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.paymentSettlement = paymentSettlement;
        this.refundSettlement = refundSettlement;
        this.clock = clock;
    }

    @Bean
    public ReconciliationService reconciliationService(
            ChargeGateway chargeGateway,
            RefundGateway refundGateway,
            PaymentProperties properties
    ) {
        return new ReconciliationService(
                StuckRecordReconciliation.ofPayments(payments, chargeGateway, paymentSettlement),
                StuckRecordReconciliation.ofRefunds(refunds, refundGateway, refundSettlement),
                properties.stuckAfter(),
                clock);
    }

    @Bean
    public ReconciliationJob reconciliationJob(ReconciliationService reconciliationService) {
        return new ReconciliationJob(reconciliationService);
    }

    @Bean
    public OutboxRelay outboxRelay(OutboxRepository outbox) {
        return new OutboxRelay(outbox, new LoggingOutboxPublisher(), clock);
    }

    @Bean
    public OutboxPublicationJob outboxPublicationJob(OutboxRelay outboxRelay) {
        return new OutboxPublicationJob(outboxRelay);
    }
}
