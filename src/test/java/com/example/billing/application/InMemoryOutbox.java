package com.example.billing.application;

import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.OutboxMessage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import tools.jackson.databind.json.JsonMapper;

/**
 * Outbox whose sequence number is the position of the event in append order, starting at 1.
 */
public final class InMemoryOutbox implements OutboxRepository {

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<OutboxEvent> events = new ArrayList<>();
    private final Map<String, Instant> published = new HashMap<>();

    @Override
    public void append(OutboxEvent event) {
        events.add(event);
    }

    @Override
    public List<OutboxMessage> findUnpublished(int limit) {
        return IntStream.range(0, events.size())
                .filter(index -> !published.containsKey(events.get(index).id()))
                .limit(limit)
                .mapToObj(index -> toMessage(index + 1L, events.get(index)))
                .toList();
    }

    @Override
    public void markPublished(String id, Instant publishedAt) {
        published.putIfAbsent(id, publishedAt);
    }

    public List<OutboxEvent> events() {
        return List.copyOf(events);
    }

    public Optional<Instant> publishedAt(String id) {
        return Optional.ofNullable(published.get(id));
    }

    private OutboxMessage toMessage(long seq, OutboxEvent event) {
        return new OutboxMessage(seq, event.id(), event.aggregateType(), event.aggregateId(), event.eventType(),
                json.writeValueAsString(event.payload()));
    }
}
