package com.example.billing.application;

import com.example.billing.domain.OutboxMessage;

public interface OutboxPublisher {

    void publish(OutboxMessage message);
}
