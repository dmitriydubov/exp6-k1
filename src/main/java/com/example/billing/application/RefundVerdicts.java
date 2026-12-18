package com.example.billing.application;

import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.RefundVerdict;
import java.util.Optional;

/**
 * Translates gateway answers into target states of a pending refund.
 */
final class RefundVerdicts {

    private static final String FAILED = "FAILED";
    private static final String REJECTED = "GATEWAY_REJECTED:";
    private static final String NOT_REFUNDED = "NOT_REFUNDED";

    private RefundVerdicts() {
    }

    static RefundVerdict fromCall(GatewayCall call) {
        GatewayReply reply = call.reply();
        return switch (reply.outcome()) {
            case SUCCEEDED -> new RefundVerdict(RefundStatus.SUCCEEDED, reply.reference(), null);
            case FAILED -> new RefundVerdict(RefundStatus.FAILED, reply.reference(), FAILED);
            case REJECTED -> new RefundVerdict(RefundStatus.FAILED, null, REJECTED + reply.httpStatus());
            case PENDING, NOT_FOUND, TRANSIENT -> new RefundVerdict(RefundStatus.PENDING, null, null);
        };
    }

    static Optional<RefundVerdict> fromStatus(GatewayReply reply) {
        return switch (reply.outcome()) {
            case SUCCEEDED -> Optional.of(new RefundVerdict(RefundStatus.SUCCEEDED, reply.reference(), null));
            case FAILED -> Optional.of(new RefundVerdict(RefundStatus.FAILED, reply.reference(), FAILED));
            case NOT_FOUND -> Optional.of(new RefundVerdict(RefundStatus.FAILED, null, NOT_REFUNDED));
            case PENDING, REJECTED, TRANSIENT -> Optional.empty();
        };
    }
}
