package io.github.milkychocolate.plugworldim.auth;

import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.persistence.SessionMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionTemplate;

public final class AuthService {
    private final UserMapper users;
    private final SessionMapper sessions;
    private final TransactionTemplate transaction;
    private final Config config;
    private final Tokens tokens;
    private final ObjectProvider<RevocationWriter> revocations;

    public AuthService(UserMapper users, SessionMapper sessions, TransactionTemplate transaction,
                       Config config, ObjectProvider<RevocationWriter> revocations) {
        this.users=users; this.sessions=sessions; this.transaction=transaction; this.config=config;
        this.tokens=new Tokens(config.signingKey()); this.revocations=revocations;
    }

    public UserMapper.UserProfile register(String username, String password, String displayName) {
        UUID id=UUID.randomUUID(); String canonical=username.toLowerCase(Locale.ROOT);
        int changed=users.insert(id,canonical,displayName,PasswordHash.create(password));
        if(changed==0)throw failure(409,"USERNAME_ALREADY_EXISTS","Username already exists.");
        requireOne(changed);
        return new UserMapper.UserProfile(id,canonical,displayName);
    }

    public Map<String,Object> login(String username,String password,String deviceId) throws java.io.IOException {
        var user=users.credentials(username.toLowerCase(Locale.ROOT));
        if(user==null||!PasswordHash.matches(password,user.passwordHash()))
            throw failure(401,"AUTH_INVALID_CREDENTIALS","Credentials are invalid.");
        SessionResult result=transaction.execute(status->{
            Objects.requireNonNull(users.lockUser(user.userId()));
            var old=sessions.lockSlot(user.userId(),"DESKTOP");
            long epoch=old==null?1:Math.addExact(old.sessionEpoch(),1);
            boolean replaced=old!=null&&"ACTIVE".equals(old.status());
            UUID sid=UUID.randomUUID();String refresh=Tokens.random();
            var slot=new SessionMapper.Slot(user.userId(),"DESKTOP",sid,epoch,Tokens.hash(refresh),
                    "ACTIVE",deviceId,Instant.now().plusSeconds(config.refreshTokenSeconds));
            requireOne(sessions.replace(slot));
            if(replaced)revokeEvent(old,"REPLACED");
            return new SessionResult(slot,refresh,replaced);
        });
        return response(Objects.requireNonNull(result));
    }

    public Map<String,Object> refresh(String refreshToken,String deviceId) throws java.io.IOException {
        SessionResult result=transaction.execute(status->{
            var slot=sessions.lockRefresh(Tokens.hash(refreshToken));
            if(slot==null)throw failure(401,"AUTH_REFRESH_REVOKED","Refresh token has been revoked.");
            if(!"DESKTOP".equals(slot.clientType())||!deviceId.equals(slot.deviceId()))
                throw failure(401,"AUTH_CLIENT_TYPE_MISMATCH","Refresh credential does not match the session.");
            active(slot);
            String next=Tokens.random();
            requireOne(sessions.rotate(slot.userId(),slot.clientType(),Tokens.hash(next),
                    Instant.now().plusSeconds(config.refreshTokenSeconds)));
            return new SessionResult(slot,next,false);
        });
        return response(Objects.requireNonNull(result));
    }

    public void logout(String accessToken) {
        Tokens.Claims claims=tokens.parse(accessToken);
        UUID userId=UUID.fromString(claims.userId());
        transaction.executeWithoutResult(status->{
            // Like login, serialize user events before locking and rechecking the session.
            if(users.lockUser(userId)==null)
                throw failure(401,"AUTH_SESSION_REVOKED","Session has been revoked.");
            var slot=sessions.lockSlot(userId,claims.clientType());
            validate(claims,slot);
            requireOne(sessions.revoke(slot.userId(),slot.clientType()));
            revokeEvent(slot,"LOGOUT");
        });
    }

    public Tokens.Claims authenticate(String token) {
        var claims=tokens.parse(token);
        validate(claims,sessions.findSlot(UUID.fromString(claims.userId()),claims.clientType()));
        return claims;
    }

    public UserMapper.UserProfile me(String token) {
        var claims=authenticate(token);
        return Objects.requireNonNull(users.findById(UUID.fromString(claims.userId())));
    }

    public List<UserMapper.UserProfile> search(String token,String username) {
        authenticate(token);var result=users.findByUsername(username.toLowerCase(Locale.ROOT));
        return result==null?List.of():List.of(result);
    }

    private void revokeEvent(SessionMapper.Slot slot,String reason) {
        var writer=revocations.getIfAvailable();
        if(writer==null)throw new IllegalStateException("Session revocation writer is unavailable");
        writer.enqueue(UUID.randomUUID(),slot.userId(),slot.sessionId(),reason);
    }

    private static void active(SessionMapper.Slot slot) {
        if(slot==null||!"ACTIVE".equals(slot.status())||!slot.expiresAt().isAfter(Instant.now()))
            throw failure(401,"AUTH_SESSION_REVOKED","Session has been revoked.");
    }
    private static void validate(Tokens.Claims claims,SessionMapper.Slot slot) {
        if(Instant.now().getEpochSecond()>=claims.expires())
            throw failure(401,"AUTH_TOKEN_EXPIRED","Access token has expired.");
        active(slot);
        if(claims.epoch()!=slot.sessionEpoch())
            throw failure(401,"AUTH_SESSION_EPOCH_STALE","Access token carries a stale session epoch.");
        if(!claims.sessionId().equals(slot.sessionId().toString()))
            throw failure(401,"AUTH_TOKEN_INVALID","Access token and session binding disagree.");
    }
    private Map<String,Object> response(SessionResult result) throws java.io.IOException {
        var slot=result.slot(); long now=Instant.now().getEpochSecond();
        var token=tokens.sign(new Tokens.Claims(slot.userId().toString(),slot.sessionId().toString(),
                slot.clientType(),slot.sessionEpoch(),now,now+config.accessTokenSeconds));
        return Map.of("session",Map.of("sessionId",slot.sessionId(),"userId",slot.userId(),"clientType",slot.clientType(),
                        "sessionEpoch",slot.sessionEpoch(),"status","ACTIVE"),
                "tokens",Map.of("accessToken",token,"accessTokenExpiresInSeconds",config.accessTokenSeconds,
                        "refreshToken",result.refresh(),"refreshTokenExpiresInSeconds",config.refreshTokenSeconds,
                        "refreshTokenDelivery","RESPONSE_BODY_FOR_OS_SECURE_STORAGE"),
                "replacedExistingSession",result.replaced());
    }
    private record SessionResult(SessionMapper.Slot slot,String refresh,boolean replaced) { }
    private static void requireOne(int count) {if(count!=1)throw new IllegalStateException("Unexpected affected row count");}
    private static ApiFailure failure(int status,String code,String message){return new ApiFailure(status,code,message);}
}
