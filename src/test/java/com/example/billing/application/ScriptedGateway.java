package com.example.billing.application;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/**
 * Gateway double: answers from per-operation queues, then from per-operation defaults, and records every call.
 */
public final class ScriptedGateway implements ChargeGateway, RefundGateway {

    public final List<ChargeOrder> charges = new ArrayList<>();
    public final List<RefundOrder> refunds = new ArrayList<>();
    public final List<String> chargeStatusQueries = new ArrayList<>();
    public final List<String> refundStatusQueries = new ArrayList<>();

    private final Deque<GatewayReply> chargeReplies = new ArrayDeque<>();
    private final Deque<GatewayReply> refundReplies = new ArrayDeque<>();
    private final Deque<GatewayReply> chargeStatusReplies = new ArrayDeque<>();
    private final Deque<GatewayReply> refundStatusReplies = new ArrayDeque<>();
    private GatewayReply chargeDefault = reply(GatewayOutcome.SUCCEEDED, "ch_1", null, 201);
    private GatewayReply refundDefault = reply(GatewayOutcome.SUCCEEDED, "re_1", null, 201);
    private GatewayReply statusDefault = transientFailure();

    public static GatewayReply reply(GatewayOutcome outcome, String reference, String declineCode, int httpStatus) {
        return new GatewayReply(outcome, reference, declineCode, httpStatus);
    }

    public static GatewayReply transientFailure() {
        return reply(GatewayOutcome.TRANSIENT, null, null, 503);
    }

    @Override
    public GatewayReply charge(ChargeOrder order) {
        charges.add(order);
        return next(chargeReplies, chargeDefault);
    }

    @Override
    public GatewayReply chargeStatus(String paymentId) {
        chargeStatusQueries.add(paymentId);
        return next(chargeStatusReplies, statusDefault);
    }

    @Override
    public GatewayReply refund(RefundOrder order) {
        refunds.add(order);
        return next(refundReplies, refundDefault);
    }

    @Override
    public GatewayReply refundStatus(String refundId) {
        refundStatusQueries.add(refundId);
        return next(refundStatusReplies, statusDefault);
    }

    public void chargeRepliesWith(GatewayReply... replies) {
        chargeReplies.addAll(List.of(replies));
    }

    public void chargesAlwaysReply(GatewayReply reply) {
        chargeDefault = reply;
    }

    public void refundRepliesWith(GatewayReply... replies) {
        refundReplies.addAll(List.of(replies));
    }

    public void refundsAlwaysReply(GatewayReply reply) {
        refundDefault = reply;
    }

    public void chargeStatusRepliesWith(GatewayReply... replies) {
        chargeStatusReplies.addAll(List.of(replies));
    }

    public void refundStatusRepliesWith(GatewayReply... replies) {
        refundStatusReplies.addAll(List.of(replies));
    }

    public int callCount() {
        return charges.size() + refunds.size() + chargeStatusQueries.size() + refundStatusQueries.size();
    }

    private static GatewayReply next(Deque<GatewayReply> queue, GatewayReply fallback) {
        return Optional.ofNullable(queue.pollFirst()).orElse(fallback);
    }
}
