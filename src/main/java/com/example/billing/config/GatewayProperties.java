package com.example.billing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the payment gateway client and of webhook signature checks; {@link #toString()} omits the secret.
 */
@ConfigurationProperties("billing.gateway")
public record GatewayProperties(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        int maxAttempts,
        Duration initialBackoff,
        String currency,
        String webhookSecret,
        Duration signatureTolerance
) {

    @Override
    public String toString() {
        return "GatewayProperties[baseUrl=" + baseUrl + ", connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + ", maxAttempts=" + maxAttempts + ", initialBackoff=" + initialBackoff
                + ", currency=" + currency + ", signatureTolerance=" + signatureTolerance + "]";
    }
}
