package com.example.billing.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Pause double that records requested durations without waiting; can be interrupted on a chosen call.
 */
public final class RecordingPause implements RetryPause {

    private final List<Duration> durations = new ArrayList<>();
    private int interruptOnCall;

    @Override
    public void await(Duration duration) throws InterruptedException {
        durations.add(duration);
        if (durations.size() == interruptOnCall) {
            throw new InterruptedException("interrupted by the test");
        }
    }

    public void interruptOnCall(int callNumber) {
        this.interruptOnCall = callNumber;
    }

    public List<Duration> durations() {
        return List.copyOf(durations);
    }
}
