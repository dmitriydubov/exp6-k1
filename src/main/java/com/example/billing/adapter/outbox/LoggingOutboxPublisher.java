package com.example.billing.adapter.outbox;

import com.example.billing.application.OutboxPublisher;
import com.example.billing.domain.OutboxMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes outbox events to the service log; the payload holds identifiers, codes and amounts only.
 */
public class LoggingOutboxPublisher implements OutboxPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(LoggingOutboxPublisher.class);

    @Override
    public void publish(OutboxMessage message) {
        LOG.info("outbox event id={} seq={} eventType={} aggregateType={} aggregateId={} payload={}",
                message.id(), message.seq(), message.eventType(), message.aggregateType(), message.aggregateId(),
                message.payload());
    }
}
