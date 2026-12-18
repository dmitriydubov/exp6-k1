package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.web.PaymentApi.OpenInvoice;
import com.example.billing.adapter.web.PaymentApi.Reply;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@Tag("risk-infra-errors")
@Tag("risk-race")
class LockTimeoutApiTest extends PaymentApiTestSupport {

    @Autowired
    DataSource dataSource;

    @Test
    @DisplayName("AC-42: an invoice row locked longer than the lock timeout makes /payments answer 409 after about 2 s")
    void lockedInvoiceIsConflict() throws Exception {
        OpenInvoice invoice = api.openInvoice("org-a");
        Reply reply;
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM invoices WHERE id = ? FOR UPDATE")) {
                lock.setString(1, invoice.id());
                try (ResultSet locked = lock.executeQuery()) {
                    assertTrue(locked.next());
                    reply = api.pay(invoice.id(), "pay-1");
                }
            } finally {
                holder.rollback();
            }
        }

        assertTrue(reply.is(409, "CONCURRENT_MODIFICATION", "transaction"), reply.json()::toString);
        assertTrue(reply.elapsed().compareTo(Duration.ofMillis(1500)) > 0, reply.elapsed()::toString);
        assertTrue(reply.elapsed().compareTo(Duration.ofSeconds(5)) < 0, reply.elapsed()::toString);
        assertEquals(0, api.count("SELECT COUNT(*) FROM payments"));
        assertTrue(GATEWAY.requests().isEmpty());
    }
}
