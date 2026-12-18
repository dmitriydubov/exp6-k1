package com.example.billing.application;

import static com.example.billing.application.ScriptedGateway.reply;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("risk-time")
class GatewayRetryTest {

    private final RecordingPause pause = new RecordingPause();

    @Test
    @DisplayName("AC-8: defaults pause PT0.2S and PT0.4S between three transient calls")
    void defaultBackoffDoubles() {
        AtomicInteger calls = new AtomicInteger();
        GatewayRetry retry = new GatewayRetry(PaymentTestFixture.DEFAULT_RETRY, pause);

        GatewayCall call = retry.call(() -> {
            calls.incrementAndGet();
            return ScriptedGateway.transientFailure();
        });

        assertEquals(3, calls.get());
        assertEquals(3, call.attempts());
        assertEquals(GatewayOutcome.TRANSIENT, call.reply().outcome());
        assertEquals(List.of(Duration.ofMillis(200), Duration.ofMillis(400)), pause.durations());
    }

    @Test
    @DisplayName("AC-8: max-attempts 5 and PT0.1S pause PT0.1S, PT0.2S, PT0.4S, PT0.8S")
    void configuredBackoffDoubles() {
        GatewayRetry retry = new GatewayRetry(new RetrySettings(5, Duration.ofMillis(100)), pause);

        GatewayCall call = retry.call(ScriptedGateway::transientFailure);

        assertEquals(5, call.attempts());
        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(400), Duration.ofMillis(800)),
                pause.durations());
    }

    @ParameterizedTest(name = "AC-8: {0} after a transient failure ends the calls")
    @EnumSource(value = GatewayOutcome.class, names = {"SUCCEEDED", "PENDING", "FAILED", "REJECTED"})
    @DisplayName("AC-8: an outcome or a refusal stops further pauses and calls")
    void finalAnswerStopsRetries(GatewayOutcome outcome) {
        Deque<GatewayReply> replies = new ArrayDeque<>(List.of(
                ScriptedGateway.transientFailure(), reply(outcome, "ch_1", null, 201), ScriptedGateway.transientFailure()));
        GatewayRetry retry = new GatewayRetry(new RetrySettings(5, Duration.ofMillis(100)), pause);

        GatewayCall call = retry.call(replies::pollFirst);

        assertEquals(2, call.attempts());
        assertEquals(outcome, call.reply().outcome());
        assertEquals(List.of(Duration.ofMillis(100)), pause.durations());
        assertEquals(1, replies.size());
    }

    @Test
    @DisplayName("AC-8: a first answer needs no pause and the fixture clock does not move")
    void firstAnswerNeedsNoPause() {
        PaymentTestFixture fx = new PaymentTestFixture();
        GatewayRetry retry = new GatewayRetry(PaymentTestFixture.DEFAULT_RETRY, fx.pause);

        GatewayCall call = retry.call(() -> reply(GatewayOutcome.SUCCEEDED, "ch_1", null, 201));

        assertEquals(1, call.attempts());
        assertTrue(fx.pause.durations().isEmpty());
        assertEquals(PaymentTestFixture.T0, fx.billing.clock.instant());
    }

    @Test
    @DisplayName("AC-8: an interrupted pause restores the interrupt flag and stops with an unknown outcome")
    void interruptedPauseStopsRetries() {
        pause.interruptOnCall(1);
        AtomicInteger calls = new AtomicInteger();
        GatewayRetry retry = new GatewayRetry(PaymentTestFixture.DEFAULT_RETRY, pause);

        GatewayCall call = retry.call(() -> {
            calls.incrementAndGet();
            return ScriptedGateway.transientFailure();
        });

        assertTrue(Thread.interrupted());
        assertFalse(Thread.currentThread().isInterrupted());
        assertEquals(1, calls.get());
        assertEquals(1, call.attempts());
        assertEquals(GatewayOutcome.TRANSIENT, call.reply().outcome());
    }
}
