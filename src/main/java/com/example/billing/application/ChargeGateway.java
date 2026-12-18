package com.example.billing.application;

/**
 * Charges of the external payment gateway; every call is made outside a database transaction.
 */
public interface ChargeGateway {

    GatewayReply charge(ChargeOrder order);

    GatewayReply chargeStatus(String paymentId);
}
