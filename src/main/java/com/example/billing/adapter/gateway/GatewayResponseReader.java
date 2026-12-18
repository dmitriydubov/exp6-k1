package com.example.billing.adapter.gateway;

import com.example.billing.application.GatewayOutcome;
import com.example.billing.application.GatewayReply;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Classifies gateway responses: only an explicit, well-formed answer closes an operation, anything else is transient.
 */
class GatewayResponseReader {

    private static final int OK = 200;
    private static final int CREATED = 201;
    private static final int NOT_FOUND = 404;
    private static final int MAX_TEXT_LENGTH = 200;
    private static final Set<Integer> REFUSALS = Set.of(400, 409, 422);
    private static final Map<String, GatewayOutcome> CHARGE_STATUSES = Map.of(
            "SUCCEEDED", GatewayOutcome.SUCCEEDED,
            "PENDING", GatewayOutcome.PENDING,
            "DECLINED", GatewayOutcome.FAILED
    );
    private static final Map<String, GatewayOutcome> REFUND_STATUSES = Map.of(
            "SUCCEEDED", GatewayOutcome.SUCCEEDED,
            "FAILED", GatewayOutcome.FAILED
    );

    private final JsonMapper json;

    GatewayResponseReader(JsonMapper json) {
        this.json = json;
    }

    GatewayReply chargeCreated(int httpStatus, byte[] body) {
        return httpStatus == CREATED ? charge(httpStatus, body) : refusalOrTransient(httpStatus);
    }

    GatewayReply chargeStatus(int httpStatus, byte[] body) {
        return httpStatus == OK ? charge(httpStatus, body) : notFoundOrTransient(httpStatus);
    }

    GatewayReply refundCreated(int httpStatus, byte[] body) {
        return httpStatus == CREATED ? refund(httpStatus, body) : refusalOrTransient(httpStatus);
    }

    GatewayReply refundStatus(int httpStatus, byte[] body) {
        return httpStatus == OK ? refund(httpStatus, body) : notFoundOrTransient(httpStatus);
    }

    static GatewayReply transientFailure(int httpStatus) {
        return new GatewayReply(GatewayOutcome.TRANSIENT, null, null, httpStatus);
    }

    private GatewayReply charge(int httpStatus, byte[] body) {
        return read(body, ChargeResponseBody.class)
                .filter(parsed -> isReference(parsed.chargeId()) && fitsColumn(parsed.declineCode()))
                .flatMap(parsed -> outcome(CHARGE_STATUSES, parsed.status())
                        .map(outcome -> new GatewayReply(outcome, parsed.chargeId(), parsed.declineCode(), httpStatus)))
                .orElseGet(() -> transientFailure(httpStatus));
    }

    private GatewayReply refund(int httpStatus, byte[] body) {
        return read(body, RefundResponseBody.class)
                .filter(parsed -> isReference(parsed.refundId()))
                .flatMap(parsed -> outcome(REFUND_STATUSES, parsed.status())
                        .map(outcome -> new GatewayReply(outcome, parsed.refundId(), null, httpStatus)))
                .orElseGet(() -> transientFailure(httpStatus));
    }

    private <T> Optional<T> read(byte[] body, Class<T> type) {
        try {
            return Optional.ofNullable(json.readValue(body, type));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }

    private static Optional<GatewayOutcome> outcome(Map<String, GatewayOutcome> known, String status) {
        return Optional.ofNullable(status).map(known::get);
    }

    private static GatewayReply refusalOrTransient(int httpStatus) {
        if (REFUSALS.contains(httpStatus)) {
            return new GatewayReply(GatewayOutcome.REJECTED, null, null, httpStatus);
        }
        return transientFailure(httpStatus);
    }

    private static GatewayReply notFoundOrTransient(int httpStatus) {
        if (httpStatus == NOT_FOUND) {
            return new GatewayReply(GatewayOutcome.NOT_FOUND, null, null, httpStatus);
        }
        return transientFailure(httpStatus);
    }

    private static boolean isReference(String value) {
        return value != null && !value.isBlank() && value.length() <= MAX_TEXT_LENGTH;
    }

    private static boolean fitsColumn(String value) {
        return value == null || value.length() <= MAX_TEXT_LENGTH;
    }
}
