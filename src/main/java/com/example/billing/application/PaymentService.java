package com.example.billing.application;

import com.example.billing.domain.Payment;

/**
 * Pays an invoice through the gateway: pending record, gateway calls outside any transaction, then the outcome.
 */
public class PaymentService {

    private final PaymentOpening opening;
    private final PaymentSettlement settlement;
    private final ChargeGateway gateway;
    private final GatewayRetry retry;

    public PaymentService(PaymentOpening opening, PaymentSettlement settlement, ChargeGateway gateway, GatewayRetry retry) {
        this.opening = opening;
        this.settlement = settlement;
        this.gateway = gateway;
        this.retry = retry;
    }

    public PaymentResult pay(String rawInvoiceId, String rawIdempotencyKey) {
        String invoiceId = InputValidator.requireKey(rawInvoiceId, "invoiceId");
        PaymentResult started = opening.open(invoiceId, InputValidator.requireKey(rawIdempotencyKey, "idempotencyKey"));
        if (started.replayed()) {
            return started;
        }
        Payment pending = started.payment();
        GatewayCall call = retry.call(() -> gateway.charge(new ChargeOrder(pending.id(), invoiceId, pending.amount())));
        return new PaymentResult(settlement.settleNow(pending, ChargeVerdicts.fromCall(call)).value(), false);
    }
}
