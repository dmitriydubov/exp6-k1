package com.example.billing.adapter.gateway;

import com.example.billing.application.RetryPause;
import java.time.Duration;

/**
 * Pause between gateway calls on the calling thread.
 */
public class ThreadSleepPause implements RetryPause {

    @Override
    public void await(Duration duration) throws InterruptedException {
        Thread.sleep(duration);
    }
}
