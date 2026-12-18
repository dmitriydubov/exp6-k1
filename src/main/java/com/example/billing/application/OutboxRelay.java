package com.example.billing.application;

import com.example.billing.domain.OutboxMessage;
import java.time.Clock;

/**
 * Hands unpublished outbox events to the publisher in creation order; a failure stops the batch at that event.
 */
public class OutboxRelay {

    private static final int BATCH_SIZE = 100;

    private final OutboxRepository outbox;
    private final OutboxPublisher publisher;
    private final Clock clock;

    public OutboxRelay(OutboxRepository outbox, OutboxPublisher publisher, Clock clock) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.clock = clock;
    }

    public void publishPending() {
        for (OutboxMessage message : outbox.findUnpublished(BATCH_SIZE)) {
            publisher.publish(message);
            outbox.markPublished(message.id(), clock.instant());
        }
    }
}
