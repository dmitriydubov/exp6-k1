package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundVerdict;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Checks records left pending since a cutoff: one gateway status query per record, then the settlement step.
 */
public final class StuckRecordReconciliation<T, V> {

    private final BiFunction<Instant, Integer, List<T>> stuck;
    private final Function<T, Optional<V>> statusQuery;
    private final BiFunction<T, V, SettlementResult<T>> settlement;
    private final Predicate<T> succeeded;

    private StuckRecordReconciliation(
            BiFunction<Instant, Integer, List<T>> stuck,
            Function<T, Optional<V>> statusQuery,
            BiFunction<T, V, SettlementResult<T>> settlement,
            Predicate<T> succeeded
    ) {
        this.stuck = stuck;
        this.statusQuery = statusQuery;
        this.settlement = settlement;
        this.succeeded = succeeded;
    }

    public static StuckRecordReconciliation<Payment, ChargeVerdict> ofPayments(
            PaymentRepository payments,
            ChargeGateway gateway,
            PaymentSettlement settlement
    ) {
        return new StuckRecordReconciliation<>(payments::findStuckPending,
                payment -> ChargeVerdicts.fromStatus(gateway.chargeStatus(payment.id())),
                settlement::settleNow,
                payment -> payment.status() == PaymentStatus.SUCCEEDED);
    }

    public static StuckRecordReconciliation<Refund, RefundVerdict> ofRefunds(
            RefundRepository refunds,
            RefundGateway gateway,
            RefundSettlement settlement
    ) {
        return new StuckRecordReconciliation<>(refunds::findStuckPending,
                refund -> RefundVerdicts.fromStatus(gateway.refundStatus(refund.id())),
                settlement::settle,
                refund -> refund.status() == RefundStatus.SUCCEEDED);
    }

    List<ReconcileOutcome> reconcile(Instant createdAtOrBefore, int limit) {
        return stuck.apply(createdAtOrBefore, limit).stream().map(this::check).toList();
    }

    private ReconcileOutcome check(T record) {
        return statusQuery.apply(record)
                .map(verdict -> ReconcileOutcome.of(settlement.apply(record, verdict), succeeded))
                .orElse(ReconcileOutcome.STILL_PENDING);
    }
}
