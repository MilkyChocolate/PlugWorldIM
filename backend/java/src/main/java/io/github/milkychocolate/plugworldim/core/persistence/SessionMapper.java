package io.github.milkychocolate.plugworldim.core.persistence;

import java.time.Instant;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

public interface SessionMapper {
    Slot findSlot(@Param("userId") UUID userId, @Param("clientType") String clientType);
    Slot lockSlot(@Param("userId") UUID userId, @Param("clientType") String clientType);
    Slot lockRefresh(@Param("hash") String hash);
    int replace(Slot slot);
    int rotate(@Param("userId") UUID userId, @Param("clientType") String clientType,
               @Param("hash") String hash, @Param("expiresAt") Instant expiresAt);
    int revoke(@Param("userId") UUID userId, @Param("clientType") String clientType);
    record Slot(UUID userId, String clientType, UUID sessionId, long sessionEpoch,
                String refreshTokenHash, String status, String deviceId, Instant expiresAt) { }
}
