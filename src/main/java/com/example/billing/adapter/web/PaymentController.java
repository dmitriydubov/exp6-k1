package com.example.billing.adapter.web;

import com.example.billing.application.PaymentQueries;
import com.example.billing.application.PaymentService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoints for paying invoices through the gateway and reading payments.
 */
@RestController
@RequestMapping("/api")
public class PaymentController {

    private final PaymentService payments;
    private final PaymentQueries queries;

    public PaymentController(PaymentService payments, PaymentQueries queries) {
        this.payments = payments;
        this.queries = queries;
    }

    @PostMapping("/invoices/{invoiceId}/payments")
    public ResponseEntity<PaymentView> pay(@PathVariable("invoiceId") String invoiceId, @RequestBody PaymentRequest req) {
        return PaymentViewMapper.paymentResponse(payments.pay(invoiceId, req.idempotencyKey()));
    }

    @GetMapping("/invoices/{invoiceId}/payments")
    public List<PaymentView> listByInvoice(@PathVariable("invoiceId") String invoiceId) {
        return PaymentViewMapper.toPaymentViews(queries.listPayments(invoiceId));
    }

    @GetMapping("/payments/{paymentId}")
    public PaymentView get(@PathVariable("paymentId") String paymentId) {
        return PaymentViewMapper.toPaymentView(queries.getPayment(paymentId), false);
    }
}
