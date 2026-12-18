package com.example.billing.application;

import java.time.Duration;

/**
 * Waits between gateway calls; independent of the service clock.
 */
public interface RetryPause {

    void await(Duration duration) throws InterruptedException;
}
