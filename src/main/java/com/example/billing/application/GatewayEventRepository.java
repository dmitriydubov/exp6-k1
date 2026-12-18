package com.example.billing.application;

import com.example.billing.domain.GatewayChargeEvent;
import java.time.Instant;

public interface GatewayEventRepository {

    boolean insertIfAbsent(GatewayChargeEvent event, Instant receivedAt);
}
