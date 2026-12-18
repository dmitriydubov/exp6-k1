package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.OutboxMessage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-order")
class OutboxRelayTest {

    private final PaymentTestFixture fx = new PaymentTestFixture();
    private final List<OutboxMessage> published = new ArrayList<>();
    private String failOnEventId = "";

    @Test
    @DisplayName("AC-30: events are published in seq order and marked with the clock time; published ones are not resent")
    void publishesInOrder() {
        appendEvents(3);
        OutboxRelay relay = relay();
        Instant publishedAt = T0.plusSeconds(5);
        fx.setNow(publishedAt);

        relay.publishPending();

        assertEquals(List.of("evt-1", "evt-2", "evt-3"), published.stream().map(OutboxMessage::id).toList());
        assertEquals(List.of(1L, 2L, 3L), published.stream().map(OutboxMessage::seq).toList());
        assertEquals("{\"paymentId\":\"pay-1\"}", published.get(0).payload());
        assertEquals(publishedAt, fx.outbox.publishedAt("evt-3").orElseThrow());

        relay.publishPending();

        assertEquals(3, published.size());
    }

    @Test
    @DisplayName("AC-30: a publisher failure stops the batch at that event and the next run starts from it")
    void failureStopsBatch() {
        appendEvents(3);
        OutboxRelay relay = relay();
        failOnEventId = "evt-2";

        assertThrows(IllegalStateException.class, relay::publishPending);

        assertEquals(T0, fx.outbox.publishedAt("evt-1").orElseThrow());
        assertTrue(fx.outbox.publishedAt("evt-2").isEmpty());
        assertTrue(fx.outbox.publishedAt("evt-3").isEmpty());

        failOnEventId = "";
        published.clear();
        relay.publishPending();

        assertEquals(List.of("evt-2", "evt-3"), published.stream().map(OutboxMessage::id).toList());
        assertEquals(T0, fx.outbox.publishedAt("evt-3").orElseThrow());
    }

    @Test
    @DisplayName("AC-30: one run publishes at most 100 events")
    void publishesBatchesOfHundred() {
        appendEvents(101);
        OutboxRelay relay = relay();

        relay.publishPending();

        assertEquals(100, published.size());
        assertTrue(fx.outbox.publishedAt("evt-101").isEmpty());
    }

    private OutboxRelay relay() {
        return new OutboxRelay(fx.outbox, message -> {
            if (message.id().equals(failOnEventId)) {
                throw new IllegalStateException("broker unavailable");
            }
            published.add(message);
        }, fx.billing.clock);
    }

    private void appendEvents(int count) {
        for (int index = 1; index <= count; index++) {
            fx.outbox.append(new OutboxEvent("evt-" + index, "PAYMENT", "pay-" + index, "PAYMENT_FAILED",
                    Map.of("paymentId", "pay-" + index), T0));
        }
    }
}
