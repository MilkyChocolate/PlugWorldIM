package io.github.milkychocolate.plugworldim.core.persistence;

import java.util.List;

/** Both statements must run in the same transaction, including the transport flush. */
public interface RevocationDeliveryMapper {
    record Pending(String eventId, String payload) {}

    List<Pending> lockPending();
    int markPublished(String eventId);
}
