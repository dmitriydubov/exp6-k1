package com.example.billing.adapter.gateway;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThreadSleepPauseTest {

    @Test
    @DisplayName("AC-8: the production pause sleeps the calling thread for the requested duration")
    void sleepsForDuration() throws InterruptedException {
        long started = System.nanoTime();

        new ThreadSleepPause().await(Duration.ofMillis(60));

        assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() >= 60);
    }
}
