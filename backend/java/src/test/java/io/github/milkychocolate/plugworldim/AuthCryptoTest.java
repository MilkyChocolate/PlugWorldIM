package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class AuthCryptoTest {
    final Tokens tokens=new Tokens("test-only-signing-key-at-least-32-bytes".getBytes(StandardCharsets.UTF_8));
    Tokens.Claims claims(long issued,long expires){return new Tokens.Claims(UUID.randomUUID().toString(),UUID.randomUUID().toString(),"DESKTOP",1,issued,expires);}
    @Test void roundTripAndTamperRejected()throws Exception{
        long now=Instant.now().getEpochSecond();var c=claims(now,now+900);var token=tokens.sign(c);
        assertThat(tokens.parse(token)).isEqualTo(c);
        assertThatThrownBy(()->new Tokens(new byte[32]).parse(token)).hasMessage("AUTH_TOKEN_INVALID");
    }
    @Test void malformedExpiredAndFutureTokensRejected()throws Exception{
        for(String token:new String[]{null,"","a.b.c","a.b.c.d","x".repeat(8193)})assertThatThrownBy(()->tokens.parse(token)).hasMessage("AUTH_TOKEN_INVALID");
        long now=Instant.now().getEpochSecond();
        String expired=tokens.sign(claims(now-100,now-1));assertThatThrownBy(()->tokens.parse(expired)).hasMessage("AUTH_TOKEN_EXPIRED");
        String future=tokens.sign(claims(now+60,now+100));assertThatThrownBy(()->tokens.parse(future)).hasMessage("AUTH_TOKEN_INVALID");
    }
    @Test void passwordUsesEntireInputAndCorruptHashFails(){
        String password="a".repeat(90)+"tail";String hash=PasswordHash.create(password);
        assertThat(PasswordHash.matches(password,hash)).isTrue();
        assertThat(PasswordHash.matches("a".repeat(90)+"other",hash)).isFalse();
        assertThatThrownBy(()->PasswordHash.matches(password,"broken")).isInstanceOf(IllegalArgumentException.class);
    }
}
