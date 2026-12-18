package com.example.billing.adapter.persistence;

import com.example.billing.application.OutboxRepository;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.OutboxMessage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Relational outbox: events are stored with a JSON payload and read back unpublished in creation order.
 */
public class JdbcOutboxRepository implements OutboxRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public JdbcOutboxRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void append(OutboxEvent event) {
        JdbcRepositorySupport.insertRow(jdbc, "outbox_events",
                "id, aggregate_type, aggregate_id, event_type, payload, created_at",
                event.id(),
                event.aggregateType(),
                event.aggregateId(),
                event.eventType(),
                json.writeValueAsString(event.payload()),
                JdbcRepositorySupport.toUtc(event.createdAt()));
    }

    @Override
    public List<OutboxMessage> findUnpublished(int limit) {
        String sql = "SELECT seq, id, aggregate_type, aggregate_id, event_type, payload FROM outbox_events "
                + "WHERE published_at IS NULL ORDER BY seq ASC LIMIT :limit";
        return JdbcRepositorySupport.queryList(jdbc, sql, Map.of("limit", limit), rs -> new OutboxMessage(
                rs.getLong("seq"),
                rs.getString("id"),
                rs.getString("aggregate_type"),
                rs.getString("aggregate_id"),
                rs.getString("event_type"),
                rs.getString("payload")));
    }

    @Override
    public void markPublished(String id, Instant publishedAt) {
        JdbcRepositorySupport.execute(jdbc, "UPDATE outbox_events SET published_at = :publishedAt WHERE id = :id AND published_at IS NULL",
                JdbcRepositorySupport.params("publishedAt", JdbcRepositorySupport.toUtc(publishedAt), "id", id));
    }
}
