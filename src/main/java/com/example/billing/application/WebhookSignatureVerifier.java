package com.example.billing.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks the {@code Gateway-Signature} header of a webhook: format, time window and HMAC-SHA256 of the raw body.
 */
public class WebhookSignatureVerifier {

    private static final Pattern HEADER = Pattern.compile("t=(\\d{1,18}),v1=([^, ]{1,128})");
    private static final String HEADER_NAME = "Gateway-Signature";
    private static final String INVALID = "INVALID_SIGNATURE";
    private static final String ALGORITHM = "HmacSHA256";
    private static final byte SEPARATOR = '.';

    private final byte[] secret;
    private final Duration tolerance;
    private final Clock clock;

    public WebhookSignatureVerifier(String secret, Duration tolerance, Clock clock) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.tolerance = tolerance;
        this.clock = clock;
    }

    public void verify(String header, byte[] body) {
        Matcher parts = HEADER.matcher(Objects.requireNonNullElse(header, ""));
        if (!parts.matches()) {
            throw BillingException.unauthorized(INVALID, HEADER_NAME);
        }
        String timestamp = parts.group(1);
        requireFresh(Long.parseLong(timestamp));
        requireMatching(timestamp, parts.group(2), body);
    }

    private void requireFresh(long epochSeconds) {
        Instant now = clock.instant();
        Duration skew = Duration.ofSeconds(epochSeconds).minus(Duration.ofSeconds(now.getEpochSecond(), now.getNano()));
        if (skew.abs().compareTo(tolerance) > 0) {
            throw BillingException.unauthorized("STALE_SIGNATURE", "t");
        }
    }

    private void requireMatching(String timestamp, String signature, byte[] body) {
        byte[] expected = sign(timestamp, body).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8))) {
            throw BillingException.unauthorized(INVALID, "v1");
        }
    }

    private String sign(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            mac.update(timestamp.getBytes(StandardCharsets.UTF_8));
            mac.update(SEPARATOR);
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", ex);
        }
    }
}
