package com.example.billing.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds webhook bodies and {@code Gateway-Signature} headers the way the payment gateway does.
 */
public final class WebhookSigner {

    public static final long T0_SECONDS = 1_804_680_000L;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private WebhookSigner() {
    }

    public static String header(String secret, long timestamp, byte[] body) {
        return "t=" + timestamp + ",v1=" + hmac(secret, timestamp, body);
    }

    public static String header(byte[] body) {
        return header(PaymentTestFixture.SECRET, T0_SECONDS, body);
    }

    public static String hmac(String secret, long timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * A {@code charge.succeeded} event for the merchant reference, occurred at 2027-03-10T11:59:00Z.
     */
    public static Map<String, Object> succeeded(String eventId, String merchantReference, String chargeId) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("eventId", eventId);
        fields.put("type", "charge.succeeded");
        fields.put("chargeId", chargeId);
        fields.put("merchantReference", merchantReference);
        fields.put("occurredAt", "2027-03-10T11:59:00Z");
        fields.put("declineCode", null);
        return fields;
    }

    public static Map<String, Object> declined(String eventId, String merchantReference, String declineCode) {
        Map<String, Object> fields = succeeded(eventId, merchantReference, "ch_9");
        fields.put("type", "charge.declined");
        fields.put("declineCode", declineCode);
        return fields;
    }

    public static byte[] json(Map<String, Object> fields) {
        return JSON.writeValueAsBytes(fields);
    }
}
