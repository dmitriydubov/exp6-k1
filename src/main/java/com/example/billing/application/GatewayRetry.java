package com.example.billing.application;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Repeats one gateway operation after transient failures, doubling the pause before each next call.
 */
public class GatewayRetry {

    private final RetrySettings settings;
    private final RetryPause pause;

    public GatewayRetry(RetrySettings settings, RetryPause pause) {
        this.settings = settings;
        this.pause = pause;
    }

    public GatewayCall call(Supplier<GatewayReply> operation) {
        GatewayCall call = new GatewayCall(operation.get(), 1);
        while (worthRetrying(call)) {
            if (!pauseAfter(call.attempts())) {
                return call;
            }
            call = new GatewayCall(operation.get(), call.attempts() + 1);
        }
        return call;
    }

    private boolean worthRetrying(GatewayCall call) {
        return call.reply().outcome() == GatewayOutcome.TRANSIENT && call.attempts() < settings.maxAttempts();
    }

    private boolean pauseAfter(int completedAttempts) {
        Duration backoff = settings.initialBackoff().multipliedBy(1L << (completedAttempts - 1));
        try {
            pause.await(backoff);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
