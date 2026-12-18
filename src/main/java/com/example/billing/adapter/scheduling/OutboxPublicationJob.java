package com.example.billing.adapter.scheduling;

import com.example.billing.application.OutboxRelay;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Publishes pending outbox events once per publication interval.
 */
public class OutboxPublicationJob {

    private final OutboxRelay relay;

    public OutboxPublicationJob(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${billing.outbox.publish-interval}")
    public void run() {
        relay.publishPending();
    }
}
