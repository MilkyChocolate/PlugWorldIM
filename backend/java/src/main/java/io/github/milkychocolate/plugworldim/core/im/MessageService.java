package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.core.persistence.MessageMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

/** Commits one message and its event before returning a result to the caller. */
public final class MessageService {
    private final MessageMapper messages;
    private final UserMapper users;
    private final AuthService auth;
    private final TransactionTemplate transaction;

    public MessageService(MessageMapper messages, UserMapper users, AuthService auth, TransactionTemplate transaction) {
        this.messages=Objects.requireNonNull(messages); this.users=Objects.requireNonNull(users);
        this.auth=Objects.requireNonNull(auth); this.transaction=Objects.requireNonNull(transaction);
    }

    public MessageMapper.Message send(String accessToken, Messages.SendRequest request) {
        Objects.requireNonNull(request);
        UUID sender=UUID.fromString(auth.authenticate(accessToken).userId());
        return Objects.requireNonNull(transaction.execute(status -> {
            if (users.lockUser(sender)==null) throw denied();
            auth.authenticate(accessToken); // Recheck after waiting for an account lock.
            Long seq=messages.lockNextSequence(request.conversationId());
            if (seq==null || !messages.activeMember(request.conversationId(),sender)) throw denied();
            var previous=messages.previous(request.conversationId(),request.requestId());
            if(previous!=null) {
                if(!sender.equals(previous.senderId()) || !request.text().equals(previous.text()))
                    throw new ApiFailure(409,"MESSAGE_REQUEST_CONFLICT","Message request conflicts with its first result.");
                return previous;
            }
            long next=Math.addExact(seq,1);
            if(messages.advanceSequence(request.conversationId(),next)!=1) throw new IllegalStateException("Sequence update failed");
            UUID message=UUID.randomUUID();
            if(messages.insertMessage(message,request.conversationId(),sender,request.requestId(),seq,request.text())!=1)
                throw new IllegalStateException("Message insert failed");
            var saved=Objects.requireNonNull(messages.byId(message));
            if(messages.insertEvent(UUID.randomUUID(),message,request.conversationId(),sender,seq,saved.createdAt(),request.text())!=1)
                throw new IllegalStateException("Message event insert failed");
            return saved;
        }));
    }
    private static ApiFailure denied() {return new ApiFailure(403,"AUTHORIZATION_DENIED","Conversation is unavailable.");}
}
