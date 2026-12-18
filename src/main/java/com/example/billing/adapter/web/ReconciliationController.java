package com.example.billing.adapter.web;

import com.example.billing.application.ReconciliationService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoint that runs one reconciliation pass over payments and refunds left pending.
 */
@RestController
@RequestMapping("/api/payments/reconcile")
public class ReconciliationController {

    private final ReconciliationService reconciliation;

    public ReconciliationController(ReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    @PostMapping
    public ReconciliationView reconcile() {
        return PaymentViewMapper.toReconciliationView(reconciliation.reconcile());
    }
}
