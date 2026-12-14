package io.github.milkychocolate.plugworldim.core.im;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import static org.assertj.core.api.Assertions.*;

class RevocationPollingLifecycleTest {
    private static final Duration DELAY = Duration.ofMillis(10);
    private static final Duration STOP = Duration.ofSeconds(3);

    @Test void retriesAfterFailureAndSpringClosesWorker() throws Exception {
        var calls = new AtomicInteger();
        var delivered = new CountDownLatch(1);
        var worker = new RevocationPollingLifecycle(() -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("test failure");
            delivered.countDown();
        }, DELAY, STOP);
        assertThat(worker.isRunning()).isFalse();
        try (var context = new GenericApplicationContext()) {
            context.registerBean(RevocationPollingLifecycle.class, () -> worker);
            context.refresh();
            assertThat(delivered.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(calls.get()).isGreaterThanOrEqualTo(2);
        }
        assertThat(worker.isRunning()).isFalse();
        int stopped = calls.get();
        Thread.sleep(40);
        assertThat(calls.get()).isEqualTo(stopped);
    }

    @Test void slowBatchNeverOverlapsAndRepeatedStartDoesNotDuplicateWorker() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var worker = new RevocationPollingLifecycle(() -> {
            calls.incrementAndGet(); entered.countDown(); await(release);
        }, DELAY, STOP);
        try {
            worker.start(); worker.start();
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(60);
            assertThat(calls.get()).isEqualTo(1);
        } finally { release.countDown(); worker.stop(); }
        assertThat(worker.isRunning()).isFalse();
    }

    @Test void stopWaitsForCurrentBatchAndRestartResumesPolling() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var worker = new RevocationPollingLifecycle(() -> {
            calls.incrementAndGet(); entered.countDown(); await(release);
        }, DELAY, STOP);
        worker.start();
        try {
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            Thread stopper = new Thread(() -> { worker.stop(); stopped.countDown(); });
            stopper.start();
            assertThat(stopped.await(50, TimeUnit.MILLISECONDS)).isFalse();
            release.countDown();
            assertThat(stopped.await(3, TimeUnit.SECONDS)).isTrue();
            int before = calls.get();
            worker.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (calls.get() == before && System.nanoTime() < deadline) Thread.sleep(5);
            assertThat(calls.get()).isGreaterThan(before);
        } finally { release.countDown(); worker.stop(); }
    }

    @Test void rejectsInvalidTiming() {
        assertThatThrownBy(() -> new RevocationPollingLifecycle(() -> {}, Duration.ZERO, STOP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RevocationPollingLifecycle(() -> {}, DELAY, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void stopDeadlineReportsFailureAndPreventsConcurrentRestart() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var worker = new RevocationPollingLifecycle(() -> {
            entered.countDown();
            // Deliberately uncooperative transport: a failed stop must not claim termination.
            while (release.getCount() != 0) {
                try { release.await(); } catch (InterruptedException ignored) { }
            }
        }, DELAY, Duration.ofMillis(30));
        try {
            worker.start();
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(worker::stop).isInstanceOf(IllegalStateException.class);
            assertThat(worker.isRunning()).isTrue();
            assertThatThrownBy(worker::start).isInstanceOf(IllegalStateException.class);
        } finally {
            release.countDown();
            long deadline = System.nanoTime() + STOP.toNanos();
            while (worker.isRunning() && System.nanoTime() < deadline) Thread.sleep(5);
            worker.stop();
        }
        assertThat(worker.isRunning()).isFalse();
    }

    private static void await(CountDownLatch latch) {
        try { if (!latch.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("Test latch timed out"); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
    }
}
