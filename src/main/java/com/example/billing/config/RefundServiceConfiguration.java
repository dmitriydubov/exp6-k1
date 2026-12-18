package com.example.billing.config;

import com.example.billing.application.GatewayRetry;
import com.example.billing.application.IdGenerator;
import com.example.billing.application.PaymentJournal;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PendingTransition;
import com.example.billing.application.RefundGateway;
import com.example.billing.application.RefundOpening;
import com.example.billing.application.RefundRepository;
import com.example.billing.application.RefundService;
import com.example.billing.application.RefundSettlement;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the refund orchestrator and its transactional steps as separate beans.
 */
@Configuration
public class RefundServiceConfiguration {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final Clock clock;

    public RefundServiceConfiguration(PaymentRepository payments, RefundRepository refunds, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.clock = clock;
    }

    @Bean
    public RefundOpening refundOpening(IdGenerator ids) {
        return new RefundOpening(payments, refunds, ids, clock);
    }

    @Bean
    public RefundSettlement refundSettlement(PaymentJournal paymentJournal) {
        return new RefundSettlement(payments, new PendingTransition<>(refunds::findById, refunds::updateIfPending),
                paymentJournal, clock);
    }

    @Bean
    public RefundService refundService(
            RefundOpening refundOpening,
            RefundSettlement refundSettlement,
            RefundGateway refundGateway,
            GatewayRetry gatewayRetry
    ) {
        return new RefundService(refundOpening, refundSettlement, refundGateway, gatewayRetry);
    }
}
