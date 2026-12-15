package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.core.persistence.MessageDeliveryMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import java.util.function.ToIntFunction;

/** One publication batch; a failed mark can lead to redelivery after reconnect or restart. */
public final class MessagePublisher {
    @FunctionalInterface public interface Transactions {
        int execute(ToIntFunction<MessageDeliveryMapper> work);
    }
    public interface Transport {
        void publish(String subject, byte[] data);
        void flush(Duration timeout) throws TimeoutException, InterruptedException;
    }

    private final Transactions transactions;
    private final Transport transport;

    public MessagePublisher(Transactions transactions, Transport transport) {
        this.transactions=Objects.requireNonNull(transactions);
        this.transport=Objects.requireNonNull(transport);
    }

    /** A flush confirms the transport round trip; the DB marker commits after this method's transaction. */
    public int publishBatch() {
        return transactions.execute(mapper -> {
            var events=mapper.lockPending();
            if(events.isEmpty()) return 0;
            for(var event:events) if(event.payload()==null)
                throw new IllegalStateException("Invalid message payload for event " + event.eventId());
            for(var event:events) transport.publish("message.created",event.payload().getBytes(StandardCharsets.UTF_8));
            try {
                transport.flush(Duration.ofSeconds(2));
            } catch(TimeoutException timeout) {
                throw new IllegalStateException("Message flush timed out",timeout);
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Message flush interrupted",interrupted);
            }
            for(var event:events) if(mapper.markPublished(event.eventId())!=1)
                throw new IllegalStateException("Expected one pending message for " + event.eventId());
            return events.size();
        });
    }
}
