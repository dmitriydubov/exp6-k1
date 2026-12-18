package com.example.billing.adapter.web;

import com.example.billing.application.PaymentResult;
import com.example.billing.application.ReconcileReport;
import com.example.billing.application.RefundResult;
import com.example.billing.application.WebhookAck;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Maps payment, refund, reconciliation and webhook results to HTTP views and response codes.
 */
public final class PaymentViewMapper {

    private PaymentViewMapper() {
    }

    public static PaymentView toPaymentView(Payment payment, boolean replayed) {
        return new PaymentView(
                payment.id(),
                payment.invoiceId(),
                payment.accountId(),
                payment.amount().toString(),
                payment.refundedAmount().toString(),
                payment.status().name(),
                payment.chargeId(),
                payment.failureReason(),
                payment.attempts(),
                payment.createdAt().toString(),
                payment.updatedAt().toString(),
                replayed
        );
    }

    public static RefundView toRefundView(Refund refund, boolean replayed) {
        return new RefundView(
                refund.id(),
                refund.paymentId(),
                refund.amount().toString(),
                refund.status().name(),
                refund.gatewayRefundId(),
                refund.failureReason(),
                refund.createdAt().toString(),
                refund.updatedAt().toString(),
                replayed
        );
    }

    public static ResponseEntity<PaymentView> paymentResponse(PaymentResult result) {
        return ResponseEntity.status(paymentStatus(result)).body(toPaymentView(result.payment(), result.replayed()));
    }

    public static ResponseEntity<RefundView> refundResponse(RefundResult result) {
        return ResponseEntity.status(refundStatus(result)).body(toRefundView(result.refund(), result.replayed()));
    }

    public static List<PaymentView> toPaymentViews(List<Payment> payments) {
        return payments.stream().map(payment -> toPaymentView(payment, false)).toList();
    }

    public static List<RefundView> toRefundViews(List<Refund> refunds) {
        return refunds.stream().map(refund -> toRefundView(refund, false)).toList();
    }

    public static HttpStatus paymentStatus(PaymentResult result) {
        if (result.replayed()) {
            return HttpStatus.OK;
        }
        return result.payment().status() == PaymentStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
    }

    public static HttpStatus refundStatus(RefundResult result) {
        if (result.replayed()) {
            return HttpStatus.OK;
        }
        return result.refund().status() == RefundStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
    }

    public static ReconciliationView toReconciliationView(ReconcileReport report) {
        return new ReconciliationView(report.checked(), report.succeeded(), report.failed(), report.stillPending());
    }

    public static WebhookAckView toAckView(WebhookAck ack) {
        return new WebhookAckView(ack.eventId(), ack.outcome().name());
    }
}
