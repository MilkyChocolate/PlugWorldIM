package io.github.milkychocolate.plugworldim.core.persistence;

import java.util.UUID;
import org.apache.ibatis.annotations.Param;

public interface UserMapper {
    UserProfile findById(@Param("userId") UUID userId);
    record UserProfile(UUID userId, String username, String displayName) { }
}
