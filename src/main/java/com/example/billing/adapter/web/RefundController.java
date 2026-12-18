package com.example.billing.adapter.web;

import com.example.billing.application.PaymentQueries;
import com.example.billing.application.RefundService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoints for partial refunds of a payment.
 */
@RestController
@RequestMapping("/api/payments/{paymentId}/refunds")
public class RefundController {

    private final RefundService refunds;
    private final PaymentQueries queries;

    public RefundController(RefundService refunds, PaymentQueries queries) {
        this.refunds = refunds;
        this.queries = queries;
    }

    @PostMapping
    public ResponseEntity<RefundView> refund(@PathVariable("paymentId") String paymentId, @RequestBody RefundRequest req) {
        return PaymentViewMapper.refundResponse(refunds.refund(paymentId, req.idempotencyKey(), req.amount()));
    }

    @GetMapping
    public List<RefundView> list(@PathVariable("paymentId") String paymentId) {
        return PaymentViewMapper.toRefundViews(queries.listRefunds(paymentId));
    }
}
