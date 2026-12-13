package io.github.milkychocolate.plugworldim.core.persistence;

import java.util.UUID;
import org.apache.ibatis.annotations.Param;

public interface UserMapper {
    UserProfile findById(@Param("userId") UUID userId);
    UserProfile findByUsername(@Param("username") String username);
    Credentials credentials(@Param("username") String username);
    UUID lockUser(@Param("userId") UUID userId);
    int insert(@Param("userId") UUID userId, @Param("username") String username,
               @Param("displayName") String displayName, @Param("passwordHash") String passwordHash);
    record UserProfile(UUID userId, String username, String displayName) { }
    record Credentials(UUID userId, String passwordHash) { }
}
