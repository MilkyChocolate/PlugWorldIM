package io.github.milkychocolate.plugworldim.core.persistence;

import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

public interface SyncMapper {
    boolean cursorExists(@Param("user") UUID user, @Param("position") long position);
    List<SyncRows.Event> userEvents(@Param("user") UUID user, @Param("position") long position,
                                    @Param("count") int count);
    boolean activeMember(@Param("user") UUID user, @Param("conversation") UUID conversation);
    Long lockNextSequence(@Param("conversation") UUID conversation);
    List<SyncRows.Message> messages(@Param("conversation") UUID conversation,
                                    @Param("after") long after, @Param("count") int count);
}
