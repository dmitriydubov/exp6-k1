package com.example.billing.application;

/**
 * Refunds of the external payment gateway; every call is made outside a database transaction.
 */
public interface RefundGateway {

    GatewayReply refund(RefundOrder order);

    GatewayReply refundStatus(String refundId);
}
