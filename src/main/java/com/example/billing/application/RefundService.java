package com.example.billing.application;

/**
 * Refunds part of a settled payment: pending record, gateway calls outside any transaction, then the outcome.
 */
public class RefundService {

    private final RefundOpening opening;
    private final RefundSettlement settlement;
    private final RefundGateway gateway;
    private final GatewayRetry retry;

    public RefundService(RefundOpening opening, RefundSettlement settlement, RefundGateway gateway, GatewayRetry retry) {
        this.opening = opening;
        this.settlement = settlement;
        this.gateway = gateway;
        this.retry = retry;
    }

    public RefundResult refund(String rawPaymentId, String rawIdempotencyKey, String rawAmount) {
        String paymentId = InputValidator.requireKey(rawPaymentId, "paymentId");
        RefundStart started = opening.open(paymentId, InputValidator.requireKey(rawIdempotencyKey, "idempotencyKey"),
                AmountValidator.requirePositiveAmount(rawAmount, "amount"));
        if (started.replayed()) {
            return new RefundResult(started.refund(), true);
        }
        RefundOrder order = new RefundOrder(started.refund().id(), started.chargeId(), started.refund().amount());
        GatewayCall call = retry.call(() -> gateway.refund(order));
        return new RefundResult(settlement.settle(started.refund(), RefundVerdicts.fromCall(call)).value(), false);
    }
}
