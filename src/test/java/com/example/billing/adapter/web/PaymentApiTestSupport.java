package com.example.billing.adapter.web;

import com.example.billing.adapter.gateway.GatewayStub;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Running service over its own in-memory database per Spring context, the shared gateway stub and a clock at T0;
 * every test starts from empty tables and default stub answers. Background reconciliation is held back for an hour.
 */
@Tag("no-mutate")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestClockConfiguration.class)
@TestPropertySource(properties = {
        "billing.gateway.initial-backoff=PT0.01S",
        "billing.payments.reconcile-interval=PT1H"
})
abstract class PaymentApiTestSupport {

    static final GatewayStub GATEWAY = GatewayStub.start();
    static final Instant T0 = TestClockConfiguration.T0;

    @Value("${local.server.port}")
    int port;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    PaymentApi api;

    @DynamicPropertySource
    static void gatewayAndDatabase(DynamicPropertyRegistry registry) {
        String url = "jdbc:h2:mem:payments-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";
        registry.add("spring.datasource.url", () -> url);
        registry.add("billing.gateway.base-url", GATEWAY::baseUrl);
    }

    @BeforeEach
    void resetState() {
        GATEWAY.reset();
        clock.set(T0);
        api = new PaymentApi(port, jdbc);
        api.cleanDatabase();
    }
}
