package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.core.persistence.RevocationDeliveryMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.function.ToIntFunction;

/** One polling cycle. The caller schedules retries; a failed commit can cause duplicate delivery. */
public final class RevocationPublisher {
    @FunctionalInterface
    public interface Transactions {
        /** Start an independent short transaction and propagate any failure after rollback. */
        int execute(ToIntFunction<RevocationDeliveryMapper> work);
    }

    public interface Transport {
        void publish(String subject, byte[] data);
        void flush(Duration timeout) throws TimeoutException, InterruptedException;
    }

    private final Transactions transactions;
    private final Transport transport;

    public RevocationPublisher(Transactions transactions, Transport transport) {
        this.transactions = Objects.requireNonNull(transactions);
        this.transport = Objects.requireNonNull(transport);
    }

    /** Returns the number of committed markers. A flush confirms the server round trip only. */
    public int publishBatch() {
        return transactions.execute(mapper -> {
            var events = mapper.lockPending();
            if (events.isEmpty()) return 0;
            // The query returns null for an invalid payload. Reject the batch before any send.
            for (var event : events) {
                if (event.payload() == null) {
                    throw new IllegalStateException("Invalid revocation payload for event " + event.eventId());
                }
            }
            for (var event : events) {
                transport.publish("session.revoked", event.payload().getBytes(StandardCharsets.UTF_8));
            }
            try {
                transport.flush(Duration.ofSeconds(2));
            } catch (TimeoutException timeout) {
                throw new IllegalStateException("Revocation flush timed out", timeout);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Revocation flush interrupted", interrupted);
            }
            for (var event : events) {
                if (mapper.markPublished(event.eventId()) != 1) {
                    throw new IllegalStateException("Expected one pending revocation for " + event.eventId());
                }
            }
            return events.size();
        });
    }
}
