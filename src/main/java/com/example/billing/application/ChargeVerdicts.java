package com.example.billing.application;

import com.example.billing.domain.ChargeVerdict;
import com.example.billing.domain.GatewayChargeEvent;
import com.example.billing.domain.PaymentStatus;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Translates gateway answers and webhook events into target states of a pending payment.
 */
final class ChargeVerdicts {

    private static final String DECLINED = "DECLINED:";
    private static final String REJECTED = "GATEWAY_REJECTED:";
    private static final String NOT_CHARGED = "NOT_CHARGED";

    private ChargeVerdicts() {
    }

    static ChargeVerdict fromCall(GatewayCall call) {
        GatewayReply reply = call.reply();
        OptionalInt attempts = OptionalInt.of(call.attempts());
        return switch (reply.outcome()) {
            case SUCCEEDED -> new ChargeVerdict(PaymentStatus.SUCCEEDED, reply.reference(), null, attempts);
            case PENDING -> new ChargeVerdict(PaymentStatus.PENDING, reply.reference(), null, attempts);
            case FAILED -> new ChargeVerdict(PaymentStatus.FAILED, reply.reference(), declined(reply.declineCode()), attempts);
            case REJECTED -> new ChargeVerdict(PaymentStatus.FAILED, null, REJECTED + reply.httpStatus(), attempts);
            case NOT_FOUND, TRANSIENT -> new ChargeVerdict(PaymentStatus.PENDING, null, null, attempts);
        };
    }

    static Optional<ChargeVerdict> fromStatus(GatewayReply reply) {
        OptionalInt keep = OptionalInt.empty();
        return switch (reply.outcome()) {
            case SUCCEEDED -> Optional.of(new ChargeVerdict(PaymentStatus.SUCCEEDED, reply.reference(), null, keep));
            case FAILED -> Optional.of(
                    new ChargeVerdict(PaymentStatus.FAILED, reply.reference(), declined(reply.declineCode()), keep));
            case NOT_FOUND -> Optional.of(new ChargeVerdict(PaymentStatus.FAILED, null, NOT_CHARGED, keep));
            case PENDING, REJECTED, TRANSIENT -> Optional.empty();
        };
    }

    static ChargeVerdict fromEvent(GatewayChargeEvent event) {
        OptionalInt keep = OptionalInt.empty();
        return switch (event.type()) {
            case CHARGE_SUCCEEDED -> new ChargeVerdict(PaymentStatus.SUCCEEDED, event.chargeId(), null, keep);
            case CHARGE_DECLINED -> new ChargeVerdict(
                    PaymentStatus.FAILED, event.chargeId(), declined(event.declineCode()), keep);
        };
    }

    private static String declined(String declineCode) {
        return DECLINED + Objects.requireNonNullElse(declineCode, "");
    }
}
