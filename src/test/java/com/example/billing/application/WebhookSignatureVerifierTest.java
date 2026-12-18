package com.example.billing.application;

import static com.example.billing.application.PaymentServiceTest.assertRefusal;
import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@Tag("risk-time")
class WebhookSignatureVerifierTest {

    private static final String VECTOR_BODY = "{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_1\","
            + "\"merchantReference\":\"pay-1\",\"occurredAt\":\"2027-03-10T11:59:00Z\",\"declineCode\":null}";
    private static final String VECTOR_V1 = "d453ef16060432e0a868a51533d1470ffe5ead7d75d6c9288fefd477a508e01e";
    private static final byte[] BODY = VECTOR_BODY.getBytes(StandardCharsets.UTF_8);

    private final PaymentTestFixture fx = new PaymentTestFixture();
    private final WebhookSignatureVerifier verifier = new WebhookSignatureVerifier(
            PaymentTestFixture.SECRET, Duration.ofMinutes(5), fx.billing.clock);

    @Test
    @DisplayName("AC-15: the reference vector is accepted and a vector with one changed digit of v1 is refused")
    void referenceVector() {
        assertEquals(146, BODY.length);
        assertEquals(VECTOR_V1, WebhookSigner.hmac(PaymentTestFixture.SECRET, T0_SECONDS, BODY));

        assertDoesNotThrow(() -> verifier.verify("t=1804680000,v1=" + VECTOR_V1, BODY));
        String changed = "t=1804680000,v1=" + VECTOR_V1.substring(0, 63) + "f";
        assertRefusal("INVALID_SIGNATURE", "v1", () -> verifier.verify(changed, BODY));
    }

    static Stream<String> malformedHeaders() {
        String hex = VECTOR_V1;
        return Stream.of(null, "", "garbage", "t=abc,v1=" + hex, "v1=" + hex + ",t=1804680000", "t=1804680000",
                "t=1804680000,v1=", "t=1804680000, v1=" + hex, "t=1804680000,v1=" + hex + " ",
                "t=1234567890123456789,v1=" + hex, "t=1804680000,v1=" + "a".repeat(129), "t=1804680000,v1=a,b",
                "t=-1804680000,v1=" + hex);
    }

    @ParameterizedTest(name = "AC-14: header \"{0}\" -> 401 INVALID_SIGNATURE Gateway-Signature")
    @MethodSource("malformedHeaders")
    @DisplayName("AC-14: a missing header or one not in the form t=<digits>,v1=<signature> is refused")
    void refusesMalformedHeader(String header) {
        assertRefusal("INVALID_SIGNATURE", "Gateway-Signature", () -> verifier.verify(header, BODY));
        assertEquals(BillingException.Kind.UNAUTHORIZED,
                assertThrows(BillingException.class, () -> verifier.verify(header, BODY)).kind());
    }

    @ParameterizedTest(name = "AC-14: t={0} is outside the five-minute window")
    @ValueSource(longs = {1_804_679_699L, 1_804_680_301L, 999_999_999_999_999_999L, 0L})
    @DisplayName("AC-14: a timestamp more than signature-tolerance away from the clock is stale")
    void refusesStaleTimestamp(long timestamp) {
        String header = WebhookSigner.header(PaymentTestFixture.SECRET, timestamp, BODY);

        assertRefusal("STALE_SIGNATURE", "t", () -> verifier.verify(header, BODY));
    }

    @ParameterizedTest(name = "AC-14: t={0} is on the edge of the window and accepted")
    @ValueSource(longs = {1_804_679_700L, 1_804_680_300L})
    @DisplayName("AC-14: timestamps exactly signature-tolerance away from the clock are accepted")
    void acceptsWindowEdges(long timestamp) {
        String header = WebhookSigner.header(PaymentTestFixture.SECRET, timestamp, BODY);

        assertDoesNotThrow(() -> verifier.verify(header, BODY));
    }

    @Test
    @DisplayName("AC-14: the window counts the clock's fraction of a second")
    void windowUsesClockNanos() {
        fx.setNow(PaymentTestFixture.T0.plusMillis(500));
        String header = WebhookSigner.header(PaymentTestFixture.SECRET, 1_804_679_700L, BODY);

        assertRefusal("STALE_SIGNATURE", "t", () -> verifier.verify(header, BODY));
    }

    static Stream<Arguments> wrongSignatures() {
        byte[] tampered = VECTOR_BODY.replace("ch_1", "ch_2").getBytes(StandardCharsets.UTF_8);
        return Stream.of(
                Arguments.of(WebhookSigner.header("other-secret", T0_SECONDS, BODY), BODY),
                Arguments.of(WebhookSigner.header(BODY), tampered),
                Arguments.of("t=1804680000,v1=" + VECTOR_V1.toUpperCase(Locale.ROOT), BODY),
                Arguments.of("t=1804680000,v1=" + VECTOR_V1.substring(1), BODY)
        );
    }

    @ParameterizedTest(name = "AC-14: wrong signature #{index} -> 401 INVALID_SIGNATURE v1")
    @MethodSource("wrongSignatures")
    @DisplayName("AC-14: another secret, a changed body, an upper-case or a shorter signature is refused")
    void refusesWrongSignature(String header, byte[] body) {
        assertRefusal("INVALID_SIGNATURE", "v1", () -> verifier.verify(header, body));
    }

    @Test
    @DisplayName("AC-14: a stale timestamp is reported before a wrong signature")
    void staleBeforeSignature() {
        assertRefusal("STALE_SIGNATURE", "t", () -> verifier.verify("t=1804679000,v1=" + VECTOR_V1, BODY));
    }

    @Test
    @Tag("risk-input-cost")
    @DisplayName("AC-14: a 4000-character header is refused in under a second")
    void refusesLongHeaderQuickly() {
        String header = "t=1804680000,v1=" + "a".repeat(3984);

        assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> assertRefusal("INVALID_SIGNATURE", "Gateway-Signature", () -> verifier.verify(header, BODY)));
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertRefusal("INVALID_SIGNATURE", "Gateway-Signature",
                () -> verifier.verify("t=" + "1".repeat(3998), BODY)));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("AC-41: neither the secret nor the signature header reach logs or exception texts")
    void secretAndSignatureDoNotLeak(CapturedOutput output) {
        String header = WebhookSigner.header("other-secret", T0_SECONDS, BODY);
        String signature = header.substring(header.indexOf("v1=") + 3);

        BillingException refused = assertThrows(BillingException.class, () -> verifier.verify(header, BODY));
        BillingException stale = assertThrows(BillingException.class,
                () -> verifier.verify("t=1804679000,v1=" + VECTOR_V1, BODY));
        verifier.verify(WebhookSigner.header(BODY), BODY);

        assertEquals("INVALID_SIGNATURE: v1", refused.getMessage());
        assertEquals("STALE_SIGNATURE: t", stale.getMessage());
        String everything = output.getAll() + refused + stale + verifier;
        assertFalse(everything.contains(PaymentTestFixture.SECRET));
        assertFalse(everything.contains(signature));
        assertFalse(everything.contains(VECTOR_V1));
    }
}
