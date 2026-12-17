package com.example.dataplatform.loader;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs a task on a daemon thread of its own, with a fixed delay between runs, from
 * {@link #start} until {@link #stop}. The task must not throw.
 */
final class PeriodicTask {

    private final String threadName;
    private final Runnable task;

    private ScheduledExecutorService scheduler;

    PeriodicTask(String threadName, Runnable task) {
        this.threadName = threadName;
        this.task = task;
    }

    synchronized void start(Duration firstDelay, Duration interval) {
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(task, firstDelay.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    synchronized boolean isRunning() {
        return scheduler != null;
    }
}
