package io.github.milkychocolate.plugworldim.core.persistence;

import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

/** Reads only unpublished message events; the row lock spans publish, flush and marking. */
public interface MessageDeliveryMapper {
    record Pending(UUID eventId, String payload) { }

    List<Pending> lockPending();
    int markPublished(@Param("eventId") UUID eventId);
}
