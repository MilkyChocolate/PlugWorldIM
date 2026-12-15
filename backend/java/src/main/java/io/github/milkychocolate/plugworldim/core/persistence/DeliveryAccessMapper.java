package io.github.milkychocolate.plugworldim.core.persistence;

import java.time.Instant;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

/** Only Core has access to members and committed messages. Never grant these tables to Gateway. */
public interface DeliveryAccessMapper {
    Instant allowed(@Param("message") UUID message, @Param("user") UUID user, @Param("session") UUID session,
                    @Param("epoch") long epoch, @Param("event") String event);
}
