package io.github.milkychocolate.plugworldim.core.persistence;

import java.time.Instant;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

public interface MessageMapper {
    Long lockNextSequence(@Param("conversation") UUID conversation);
    boolean activeMember(@Param("conversation") UUID conversation, @Param("sender") UUID sender);
    Message previous(@Param("conversation") UUID conversation, @Param("request") UUID request);
    int advanceSequence(@Param("conversation") UUID conversation, @Param("next") long next);
    int insertMessage(@Param("message") UUID message, @Param("conversation") UUID conversation,
                      @Param("sender") UUID sender, @Param("request") UUID request,
                      @Param("seq") long seq, @Param("text") String text);
    Message byId(@Param("message") UUID message);
    int insertEvent(@Param("event") UUID event, @Param("message") UUID message,
                    @Param("conversation") UUID conversation, @Param("sender") UUID sender,
                    @Param("seq") long seq, @Param("createdAt") Instant createdAt,
                    @Param("text") String text);
    record Message(UUID messageId, UUID conversationId, UUID senderId, UUID requestId,
                   long seq, String text, Instant createdAt) { }
}
