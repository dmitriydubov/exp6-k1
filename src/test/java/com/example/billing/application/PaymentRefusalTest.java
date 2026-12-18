package com.example.billing.application;

import static com.example.billing.application.PaymentServiceTest.assertRefusal;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class PaymentRefusalTest {

    static Stream<Arguments> invalidRequests() {
        String valid = "pay-1";
        return Stream.of(
                Arguments.of("bad id", valid, "invoiceId"),
                Arguments.of("bad id", null, "invoiceId"),
                Arguments.of(null, valid, "invoiceId"),
                Arguments.of("INVOICE", null, "idempotencyKey"),
                Arguments.of("INVOICE", "", "idempotencyKey"),
                Arguments.of("INVOICE", "   ", "idempotencyKey"),
                Arguments.of("INVOICE", "k".repeat(65), "idempotencyKey"),
                Arguments.of("INVOICE", "bad key", "idempotencyKey"),
                Arguments.of("unknown-1", "bad key", "idempotencyKey")
        );
    }

    @ParameterizedTest(name = "AC-11 (a): invoiceId={0}, idempotencyKey={1} -> 400 {2}")
    @MethodSource("invalidRequests")
    @Tag("risk-storage")
    @DisplayName("AC-11 (a): invalid invoiceId or idempotencyKey is refused before any lookup")
    void refusesInvalidInput(String invoiceId, String key, String field) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        String target = "INVOICE".equals(invoiceId) ? invoice.id() : invoiceId;

        assertRefusal("VALIDATION", field, () -> fx.pay(target, key));

        assertNothingWritten(fx);
        assertTrue(fx.invoices.lockedIds().isEmpty());
    }

    @Test
    @Tag("risk-storage")
    @DisplayName("AC-11 (a): a 64-character key passes validation")
    void acceptsLongestKey() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");

        Payment payment = fx.pay(invoice.id(), "k".repeat(64)).payment();

        assertEquals("k".repeat(64), payment.idempotencyKey());
    }

    @Test
    @DisplayName("AC-11 (b): an unknown invoice is 404 with the invoice id")
    void refusesUnknownInvoice() {
        PaymentTestFixture fx = new PaymentTestFixture();

        assertRefusal("NOT_FOUND", "unknown-1", () -> fx.pay("unknown-1", "pay-1"));

        assertNothingWritten(fx);
    }

    @ParameterizedTest(name = "AC-11 (d): invoice {0} -> 422 INVOICE_NOT_OPEN")
    @EnumSource(value = InvoiceStatus.class, names = {"PAID", "VOID"})
    @Tag("risk-state")
    @DisplayName("AC-11 (d): a PAID or VOID invoice is refused with its status")
    void refusesClosedInvoice(InvoiceStatus status) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.billing.invoices.updateStatus(invoice.id(), status, null);

        assertRefusal("INVOICE_NOT_OPEN", status.name(), () -> fx.pay(invoice.id(), "pay-1"));

        assertNothingWritten(fx);
    }

    @Test
    @Tag("risk-state")
    @DisplayName("AC-11 (e): a PENDING payment with another key is 409 PAYMENT_IN_PROGRESS with its id")
    void refusesSecondPendingPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment pending = fx.pendingPayment("org-a");
        int calls = fx.gateway.charges.size();

        assertRefusal("PAYMENT_IN_PROGRESS", pending.id(), () -> fx.pay(pending.invoiceId(), "pay-2"));

        assertEquals(calls, fx.gateway.charges.size());
        assertEquals(1, fx.payments.all().size());
        assertEquals(PaymentStatus.PENDING, fx.payment(pending.id()).status());
    }

    private static void assertNothingWritten(PaymentTestFixture fx) {
        assertTrue(fx.gateway.charges.isEmpty());
        assertTrue(fx.payments.all().isEmpty());
        assertTrue(fx.outbox.events().isEmpty());
    }
}
