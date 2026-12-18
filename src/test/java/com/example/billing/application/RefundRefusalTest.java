package com.example.billing.application;

import static com.example.billing.application.PaymentServiceTest.assertRefusal;
import static com.example.billing.application.PaymentTestFixture.T0;
import static com.example.billing.application.PaymentTestFixture.money;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class RefundRefusalTest {

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of("bad id", "ref-1", "30.00", "paymentId"),
                Arguments.of("bad id", null, null, "paymentId"),
                Arguments.of("PAYMENT", null, "30.00", "idempotencyKey"),
                Arguments.of("PAYMENT", "   ", "30.00", "idempotencyKey"),
                Arguments.of("PAYMENT", "k".repeat(65), "30.00", "idempotencyKey"),
                Arguments.of("PAYMENT", "bad key", "abc", "idempotencyKey"),
                Arguments.of("PAYMENT", "ref-1", null, "amount"),
                Arguments.of("PAYMENT", "ref-1", "0.00", "amount"),
                Arguments.of("PAYMENT", "ref-1", "-1.00", "amount"),
                Arguments.of("PAYMENT", "ref-1", "30.001", "amount"),
                Arguments.of("PAYMENT", "ref-1", "abc", "amount"),
                Arguments.of("PAYMENT", "ref-1", "1E+20000000", "amount"),
                Arguments.of("PAYMENT", "ref-1", "1000000000000.00", "amount"),
                Arguments.of("unknown-1", "ref-1", "0.00", "amount")
        );
    }

    @ParameterizedTest(name = "AC-26 (a): paymentId={0}, key={1}, amount={2} -> 400 {3}")
    @MethodSource("invalidRequests")
    @Tag("risk-storage")
    @Tag("risk-input-cost")
    @DisplayName("AC-26 (a): invalid paymentId, idempotencyKey or amount is refused before any lookup")
    void refusesInvalidInput(String paymentId, String key, String amount, String field) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        String target = "PAYMENT".equals(paymentId) ? payment.id() : paymentId;

        assertRefusal("VALIDATION", field, () -> fx.refund(target, key, amount));

        assertNoRefundWritten(fx);
        assertTrue(fx.payments.lockedIds().isEmpty());
    }

    @Test
    @Tag("risk-money")
    @DisplayName("AC-26 (a): 0.01 passes validation")
    void acceptsSmallestAmount() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");

        Refund refund = fx.refund(payment.id(), "ref-1", "0.01").refund();

        assertEquals(money("0.01"), refund.amount());
    }

    @Test
    @DisplayName("AC-26 (b): an unknown payment is 404 with the payment id")
    void refusesUnknownPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();

        assertRefusal("NOT_FOUND", "unknown-1", () -> fx.refund("unknown-1", "ref-1", "30.00"));

        assertNoRefundWritten(fx);
    }

    @ParameterizedTest(name = "AC-26 (d): payment {0} -> 422 PAYMENT_NOT_REFUNDABLE")
    @EnumSource(value = PaymentStatus.class, names = {"PENDING", "FAILED", "REFUNDED"})
    @Tag("risk-state")
    @DisplayName("AC-26 (d): a PENDING, FAILED or REFUNDED payment is refused with its status")
    void refusesPaymentInWrongStatus(PaymentStatus status) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment succeeded = fx.succeededPayment("org-a");
        fx.payments.put(new Payment(succeeded.id(), succeeded.invoiceId(), succeeded.accountId(),
                succeeded.idempotencyKey(), succeeded.amount(), succeeded.refundedAmount(), status, succeeded.chargeId(),
                null, 1, T0, T0));

        assertRefusal("PAYMENT_NOT_REFUNDABLE", status.name(), () -> fx.refund(succeeded.id(), "ref-1", "30.00"));

        assertNoRefundWritten(fx);
    }

    @Test
    @Tag("risk-money")
    @DisplayName("AC-26 (e): successful and pending refunds reduce the balance; 40.51 of 40.50 is refused")
    void refusesAmountAboveBalance() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.refund(payment.id(), "ref-1", "30.00");
        fx.gateway.refundsAlwaysReply(ScriptedGateway.transientFailure());
        Refund pending = fx.refund(payment.id(), "ref-2", "50.00").refund();
        int calls = fx.gateway.refunds.size();

        assertEquals(RefundStatus.PENDING, pending.status());
        assertRefusal("REFUND_EXCEEDS_PAYMENT", "40.50", () -> fx.refund(payment.id(), "ref-3", "40.51"));
        assertEquals(calls, fx.gateway.refunds.size());
        assertEquals(2, fx.refunds.all().size());

        fx.gateway.refundsAlwaysReply(ScriptedGateway.reply(GatewayOutcome.SUCCEEDED, "re_3", null, 201));
        Refund exact = fx.refund(payment.id(), "ref-3", "40.50").refund();

        assertEquals(RefundStatus.SUCCEEDED, exact.status());
        assertEquals(money("70.50"), fx.payment(payment.id()).refundedAmount());
    }

    private static void assertNoRefundWritten(PaymentTestFixture fx) {
        assertTrue(fx.gateway.refunds.isEmpty());
        assertTrue(fx.refunds.all().isEmpty());
        assertTrue(fx.outboxEvents("PAYMENT_REFUNDED").isEmpty());
    }
}
