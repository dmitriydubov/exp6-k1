package com.example.billing.application;

import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.OutboxMessage;
import java.time.Instant;
import java.util.List;

public interface OutboxRepository {

    void append(OutboxEvent event);

    List<OutboxMessage> findUnpublished(int limit);

    void markPublished(String id, Instant publishedAt);
}
