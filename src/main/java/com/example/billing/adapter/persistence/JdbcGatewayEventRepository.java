package com.example.billing.adapter.persistence;

import com.example.billing.application.GatewayEventRepository;
import com.example.billing.domain.GatewayChargeEvent;
import java.time.Instant;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Accepted payment gateway webhook events, unique by {@code event_id}.
 */
public class JdbcGatewayEventRepository implements GatewayEventRepository {

    private static final Map<String, String> WIRE_TYPES = Map.of(
            "CHARGE_SUCCEEDED", "charge.succeeded",
            "CHARGE_DECLINED", "charge.declined"
    );

    private final JdbcClient jdbc;

    public JdbcGatewayEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(GatewayChargeEvent event, Instant receivedAt) {
        return JdbcRepositorySupport.tryInsertRow(jdbc, "payment_gateway_events",
                "event_id, event_type, merchant_reference, charge_id, occurred_at, received_at",
                event.eventId(),
                WIRE_TYPES.get(event.type().name()),
                event.merchantReference(),
                event.chargeId(),
                JdbcRepositorySupport.toUtc(event.occurredAt()),
                JdbcRepositorySupport.toUtc(receivedAt));
    }
}
