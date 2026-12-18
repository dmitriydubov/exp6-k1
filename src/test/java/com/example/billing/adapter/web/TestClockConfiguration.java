package com.example.billing.adapter.web;

import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
public class TestClockConfiguration {

    public static final Instant T0 = Instant.parse("2027-03-10T12:00:00Z");

    @Bean
    @Primary
    public MutableClock testClock() {
        return new MutableClock(T0);
    }
}
