package com.example.billing.adapter.outbox;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.OutboxMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class LoggingOutboxPublisherTest {

    @Test
    @DisplayName("AC-30: the publication adapter logs id, seq, eventType, aggregate and payload of the event")
    void logsEvent(CapturedOutput output) {
        OutboxMessage message = new OutboxMessage(7L, "evt-1", "INVOICE", "inv-1", "INVOICE_PAID",
                "{\"invoiceId\":\"inv-1\",\"amount\":\"120.50\"}");

        new LoggingOutboxPublisher().publish(message);

        assertTrue(output.getOut().contains("outbox event id=evt-1 seq=7 eventType=INVOICE_PAID aggregateType=INVOICE "
                + "aggregateId=inv-1 payload={\"invoiceId\":\"inv-1\",\"amount\":\"120.50\"}"), output.getOut());
    }
}
