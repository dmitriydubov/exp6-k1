package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.example.billing.adapter.gateway.RestClientPaymentGateway;
import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@Tag("no-mutate")
@Tag("risk-infra-errors")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestClockConfiguration.class)
@TestPropertySource(properties = {
        "billing.gateway.initial-backoff=PT0.01S",
        "billing.payments.reconcile-interval=PT1H"
})
class PaymentClosedPortApiTest {

    @MockitoSpyBean
    RestClientPaymentGateway gateway;

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcClient jdbc;

    private PaymentApi api;

    @DynamicPropertySource
    static void closedGatewayAndDatabase(DynamicPropertyRegistry registry) {
        String url = "jdbc:h2:mem:payments-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";
        String gatewayUrl = "http://127.0.0.1:" + closedPort();
        registry.add("spring.datasource.url", () -> url);
        registry.add("billing.gateway.base-url", () -> gatewayUrl);
    }

    @BeforeEach
    void cleanDatabase() {
        api = new PaymentApi(port, jdbc);
        api.cleanDatabase();
    }

    @Test
    @DisplayName("AC-7: a gateway address with a closed port gets max-attempts connection attempts and the payment stays PENDING")
    void closedPortLeavesPaymentPending() {
        OpenInvoice invoice = api.openInvoice("org-a");

        Reply reply = api.pay(invoice.id(), "pay-1");

        assertEquals(202, reply.status());
        assertEquals(List.of("PENDING", "3"), List.of(reply.text("status"), reply.text("attempts")));
        assertNull(reply.text("chargeId"));
        assertNull(reply.text("failureReason"));
        verify(gateway, times(3)).charge(any());
        assertEquals("OPEN", api.get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, api.count("SELECT COUNT(*) FROM outbox_events"));
    }

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
