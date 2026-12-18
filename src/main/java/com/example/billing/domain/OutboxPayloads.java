package com.example.billing.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Field sets of the integration events announced through the outbox: identifiers, codes and two-decimal amounts.
 */
public final class OutboxPayloads {

    private OutboxPayloads() {
    }

    public static Map<String, String> invoicePaid(Invoice invoice, Payment payment, Instant paidAt) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("invoiceId", invoice.id());
        payload.put("accountId", invoice.accountId());
        payload.put("subscriptionId", invoice.subscriptionId());
        payload.put("paymentId", payment.id());
        payload.put("amount", payment.amount().toString());
        payload.put("paidAt", paidAt.toString());
        return payload;
    }

    public static Map<String, String> paymentFailed(Payment payment) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("paymentId", payment.id());
        payload.put("invoiceId", payment.invoiceId());
        payload.put("reason", payment.failureReason());
        return payload;
    }

    public static Map<String, String> paymentRefunded(Payment payment, Refund refund) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("paymentId", payment.id());
        payload.put("refundId", refund.id());
        payload.put("amount", refund.amount().toString());
        payload.put("refundedTotal", payment.refundedAmount().toString());
        return payload;
    }
}
