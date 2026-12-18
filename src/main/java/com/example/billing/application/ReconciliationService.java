package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundVerdict;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One reconciliation pass: up to 100 payments, then up to 100 refunds pending longer than the threshold.
 */
public class ReconciliationService {

    private static final int BATCH_SIZE = 100;

    private final StuckRecordReconciliation<Payment, ChargeVerdict> payments;
    private final StuckRecordReconciliation<Refund, RefundVerdict> refunds;
    private final Duration stuckAfter;
    private final Clock clock;

    public ReconciliationService(
            StuckRecordReconciliation<Payment, ChargeVerdict> payments,
            StuckRecordReconciliation<Refund, RefundVerdict> refunds,
            Duration stuckAfter,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.stuckAfter = stuckAfter;
        this.clock = clock;
    }

    public ReconcileReport reconcile() {
        Instant cutoff = clock.instant().minus(stuckAfter);
        List<ReconcileOutcome> outcomes = new ArrayList<>(payments.reconcile(cutoff, BATCH_SIZE));
        outcomes.addAll(refunds.reconcile(cutoff, BATCH_SIZE));
        return new ReconcileReport(
                outcomes.size(),
                count(outcomes, ReconcileOutcome.SUCCEEDED),
                count(outcomes, ReconcileOutcome.FAILED),
                count(outcomes, ReconcileOutcome.STILL_PENDING)
        );
    }

    private static int count(List<ReconcileOutcome> outcomes, ReconcileOutcome wanted) {
        return (int) outcomes.stream().filter(wanted::equals).count();
    }
}
