package io.github.milkychocolate.plugworldim.core.im;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;

/** Register explicitly after the transport connection; this component never owns that connection. */
public final class RevocationPollingLifecycle implements SmartLifecycle {
    private static final System.Logger LOG = System.getLogger(RevocationPollingLifecycle.class.getName());
    private final Runnable publish;
    private final long delayNanos;
    private final long stopNanos;
    private final String workerName;
    private volatile boolean stopping;
    private volatile ScheduledExecutorService executor;

    public RevocationPollingLifecycle(RevocationPublisher publisher, Duration delay, Duration stopTimeout) {
        this(Objects.requireNonNull(publisher)::publishBatch, delay, stopTimeout, "session-revocation");
    }

    RevocationPollingLifecycle(Runnable publish, Duration delay, Duration stopTimeout) {
        this(publish, delay, stopTimeout, "session-revocation");
    }

    RevocationPollingLifecycle(Runnable publish, Duration delay, Duration stopTimeout, String workerName) {
        this.publish = Objects.requireNonNull(publish);
        delayNanos = positiveNanos(delay);
        stopNanos = positiveNanos(stopTimeout);
        this.workerName = Objects.requireNonNull(workerName);
    }

    private static long positiveNanos(Duration duration) {
        long nanos = Objects.requireNonNull(duration).toNanos();
        if (nanos <= 0) throw new IllegalArgumentException("Polling durations must be positive");
        return nanos;
    }

    @Override public synchronized void start() {
        if (executor != null && !executor.isTerminated()) {
            if (stopping) throw new IllegalStateException("Previous publication is still stopping");
            return;
        }
        stopping = false;
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, workerName + "-publisher");
            thread.setDaemon(false);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::poll, 0, delayNanos, TimeUnit.NANOSECONDS);
    }

    private void poll() {
        if (stopping) return;
        try {
            publish.run();
        } catch (RuntimeException failure) {
            // A failed batch remains pending. Do not leak payloads, credentials or driver messages.
            LOG.log(System.Logger.Level.WARNING, "{0} batch failed ({1}); retry on next poll",
                    workerName, failure.getClass().getSimpleName());
        }
    }

    @Override public synchronized void stop() {
        stopping = true;
        if (executor == null) return;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(stopNanos, TimeUnit.NANOSECONDS)) {
                executor.shutdownNow();
                throw new IllegalStateException("Revocation publisher did not stop within its deadline");
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while stopping revocation publisher", interrupted);
        }
    }

    @Override public boolean isRunning() {
        var current = executor;
        return current != null && !current.isTerminated();
    }

    // Stop before a transport lifecycle registered with a lower phase.
    @Override public int getPhase() { return Integer.MAX_VALUE; }
}
