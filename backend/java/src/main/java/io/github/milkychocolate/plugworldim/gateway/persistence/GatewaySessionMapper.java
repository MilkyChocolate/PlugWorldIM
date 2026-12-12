package io.github.milkychocolate.plugworldim.gateway.persistence;

import java.time.Instant;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

/** Read-only methods; PostgreSQL role grants must enforce this boundary too. */
public interface GatewaySessionMapper {
    SessionSlot findSlot(@Param("userId") UUID userId, @Param("clientType") String clientType);
    String findRevocationReason(@Param("userId") UUID userId, @Param("sessionId") UUID sessionId);
    record SessionSlot(UUID sessionId, String clientType, long sessionEpoch, String status, Instant expiresAt) { }
}
