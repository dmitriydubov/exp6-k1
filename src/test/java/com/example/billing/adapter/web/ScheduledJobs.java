package com.example.billing.adapter.web;

import java.util.List;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * Finds a fixed-delay job registered by {@code @Scheduled} among the context's scheduled tasks.
 */
final class ScheduledJobs {

    private ScheduledJobs() {
    }

    static IntervalTask task(List<ScheduledTaskHolder> holders, String method) {
        return holders.stream()
                .flatMap(holder -> holder.getScheduledTasks().stream())
                .map(ScheduledTask::getTask)
                .filter(task -> task.toString().endsWith(method))
                .map(IntervalTask.class::cast)
                .findAny()
                .orElseThrow(() -> new AssertionError("no scheduled task " + method));
    }
}
