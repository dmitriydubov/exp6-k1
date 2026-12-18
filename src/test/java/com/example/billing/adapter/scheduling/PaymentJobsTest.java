package com.example.billing.adapter.scheduling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.OutboxRelay;
import com.example.billing.application.PaymentTestFixture;
import com.example.billing.domain.OutboxMessage;
import com.example.billing.domain.Payment;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentJobsTest {

    @Test
    @DisplayName("AC-22: the reconciliation job runs one reconciliation pass")
    void reconciliationJobRunsReconciliation() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment pending = fx.pendingPayment("org-a");
        fx.setNow(PaymentTestFixture.T0.plusSeconds(15 * 60));

        new ReconciliationJob(fx.reconciliation).run();

        assertEquals(List.of(pending.id()), fx.gateway.chargeStatusQueries);
    }

    @Test
    @DisplayName("AC-30: the publication job publishes pending outbox events")
    void publicationJobPublishes() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.succeededPayment("org-a");
        List<OutboxMessage> published = new ArrayList<>();

        new OutboxPublicationJob(new OutboxRelay(fx.outbox, published::add, fx.billing.clock)).run();

        assertEquals(1, published.size());
        assertTrue(fx.outbox.publishedAt(published.get(0).id()).isPresent());
    }
}
