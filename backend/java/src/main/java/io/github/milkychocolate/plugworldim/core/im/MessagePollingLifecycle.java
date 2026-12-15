package io.github.milkychocolate.plugworldim.core.im;

import java.time.Duration;
import java.util.Objects;
import org.springframework.context.SmartLifecycle;

/** Runs message batches until Spring stops the worker before closing NATS. */
public final class MessagePollingLifecycle implements SmartLifecycle {
    private final RevocationPollingLifecycle worker;

    public MessagePollingLifecycle(MessagePublisher publisher, Duration delay, Duration stopTimeout) {
        worker=new RevocationPollingLifecycle(Objects.requireNonNull(publisher)::publishBatch,
                delay,stopTimeout,"message");
    }

    @Override public void start() {worker.start();}
    @Override public void stop() {worker.stop();}
    @Override public boolean isRunning() {return worker.isRunning();}
    @Override public int getPhase() {return worker.getPhase();}
}
