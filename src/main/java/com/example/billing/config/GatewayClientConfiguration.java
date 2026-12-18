package com.example.billing.config;

import com.example.billing.adapter.gateway.RestClientPaymentGateway;
import com.example.billing.adapter.gateway.ThreadSleepPause;
import com.example.billing.application.GatewayRetry;
import com.example.billing.application.RetrySettings;
import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the payment gateway HTTP client with connect and read timeouts, and the retry policy of gateway calls.
 */
@Configuration
@EnableConfigurationProperties({GatewayProperties.class, PaymentProperties.class, OutboxProperties.class})
public class GatewayClientConfiguration {

    @Bean
    public RestClientPaymentGateway paymentGateway(GatewayProperties gateway, JsonMapper json) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(gateway.connectTimeout()).build());
        requests.setReadTimeout(gateway.readTimeout());
        RestClient client = RestClient.builder()
                .baseUrl(gateway.baseUrl())
                .requestFactory(requests)
                .build();
        return new RestClientPaymentGateway(client, json, gateway.currency());
    }

    @Bean
    public GatewayRetry gatewayRetry(GatewayProperties gateway) {
        return new GatewayRetry(new RetrySettings(gateway.maxAttempts(), gateway.initialBackoff()), new ThreadSleepPause());
    }
}
