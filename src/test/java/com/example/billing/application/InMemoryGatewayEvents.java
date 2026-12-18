package com.example.billing.application;

import com.example.billing.domain.GatewayChargeEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class InMemoryGatewayEvents implements GatewayEventRepository {

    private final Map<String, GatewayChargeEvent> accepted = new LinkedHashMap<>();
    private final Map<String, Instant> receivedAt = new LinkedHashMap<>();

    @Override
    public boolean insertIfAbsent(GatewayChargeEvent event, Instant received) {
        if (accepted.putIfAbsent(event.eventId(), event) != null) {
            return false;
        }
        receivedAt.put(event.eventId(), received);
        return true;
    }

    public Optional<GatewayChargeEvent> find(String eventId) {
        return Optional.ofNullable(accepted.get(eventId));
    }

    public Optional<Instant> receivedAt(String eventId) {
        return Optional.ofNullable(receivedAt.get(eventId));
    }

    public int size() {
        return accepted.size();
    }
}
