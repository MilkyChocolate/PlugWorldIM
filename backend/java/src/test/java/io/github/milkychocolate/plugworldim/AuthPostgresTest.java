package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.*;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.persistence.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;

/** Actual PostgreSQL 16 and production MyBatis; the event adapter is a test fixture only. */
class AuthPostgresTest {
    @TempDir static Path directory;
    static EmbeddedPostgres postgres;
    static ConfigurableApplicationContext context;
    static ConfigurableApplicationContext gatewayContext;
    static AuthService auth;
    static JdbcTemplate db;
    static Config config;
    static final AtomicInteger eventMode=new AtomicInteger();
    static final String PASSWORD="a-secure-test-password";

    @BeforeAll static void start() throws Exception {
        postgres=EmbeddedPostgres.builder().setPort(0).start();
        try {
            var file=ConfigTest.write(directory,Map.of("postgresPort",postgres.getPort(),"postgresUser","postgres","postgresDatabase","postgres"));
            config=Config.read(file.toString());
            var app=Main.application(ServiceRole.CORE,config,0);
            // This suite deliberately injects event failures; production wiring is tested separately.
            app.addInitializers(c->c.addBeanFactoryPostProcessor(factory->
                    factory.getBeanDefinition("sessionOutbox").setAutowireCandidate(false)));
            app.addInitializers(c->c.getBeanFactory().registerSingleton("testRevocationWriter",(RevocationWriter)(id,user,session,reason)->{
                if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Missing transaction");
                if(eventMode.get()==1)throw new IllegalStateException("Injected event failure");
                var ds=c.getBean(DataSource.class);
                var connection=DataSourceUtils.getConnection(ds);
                try(var statement=connection.prepareStatement("INSERT INTO test_revocations VALUES(?,?,?,?)")) {
                    statement.setObject(1,id);statement.setObject(2,user);statement.setObject(3,session);statement.setString(4,reason);
                    statement.executeUpdate();
                } catch(java.sql.SQLException failure){throw new IllegalStateException(failure);}
                finally{DataSourceUtils.releaseConnection(connection,ds);}
                if(eventMode.get()==2)throw new IllegalStateException("Injected post-insert failure");
            }));
            context=app.run();auth=context.getBean(AuthService.class);db=new JdbcTemplate(context.getBean(DataSource.class));
            db.execute("CREATE TABLE users(user_id uuid PRIMARY KEY,username text UNIQUE NOT NULL,display_name text NOT NULL,password_hash text NOT NULL)");
            db.execute("CREATE TABLE sessions(user_id uuid REFERENCES users,client_type text,session_id uuid UNIQUE NOT NULL,session_epoch bigint NOT NULL CHECK(session_epoch>0),refresh_token_hash text UNIQUE,status text NOT NULL,device_id text NOT NULL,expires_at timestamptz NOT NULL,updated_at timestamptz DEFAULT now(),PRIMARY KEY(user_id,client_type))");
            db.execute("CREATE TABLE test_revocations(event_id uuid PRIMARY KEY,user_id uuid,session_id uuid,reason text)");
            db.execute("CREATE TABLE user_sync_events(user_id uuid,event_type text,payload jsonb,cursor_id bigserial)");
            db.execute("CREATE ROLE gateway_test LOGIN");
            db.execute("GRANT USAGE ON SCHEMA public TO gateway_test");
            db.execute("GRANT SELECT(user_id,client_type,session_id,session_epoch,status,expires_at) ON sessions TO gateway_test");
            db.execute("GRANT SELECT(user_id,event_type,payload,cursor_id) ON user_sync_events TO gateway_test");
            int corePort=((ServletWebServerApplicationContext)context).getWebServer().getPort();
            var gatewayFile=ConfigTest.write(directory,Map.of("postgresPort",postgres.getPort(),"postgresUser","gateway_test", "postgresDatabase","postgres","coreUrl","http://127.0.0.1:"+corePort));
            gatewayContext=Main.application(ServiceRole.GATEWAY,Config.read(gatewayFile.toString()),0).run();
        } catch(Exception failure) {if(gatewayContext!=null)gatewayContext.close();if(context!=null)context.close();postgres.close();throw failure;}
    }
    @AfterAll static void stop()throws Exception{try{if(gatewayContext!=null)gatewayContext.close();if(context!=null)context.close();}finally{if(postgres!=null)postgres.close();}}
    @BeforeEach void clean(){eventMode.set(0);db.execute("TRUNCATE user_sync_events,test_revocations,sessions,users");}
    static String access(Map<String,Object> response){return (String)((Map<?,?>)response.get("tokens")).get("accessToken");}
    static String refresh(Map<String,Object> response){return (String)((Map<?,?>)response.get("tokens")).get("refreshToken");}
    static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action,String code){
        assertThatThrownBy(action).isInstanceOf(ApiFailure.class).hasMessage(code);
    }
    static void register(){auth.register("Alice",PASSWORD,"Alice");}

    @Test void registerLoginLookupAndInvalidCredentials()throws Exception{
        register();assertCode(()->auth.register("ALICE",PASSWORD,"Other"),"USERNAME_ALREADY_EXISTS");
        assertCode(()->auth.login("alice","incorrect-password","pc"),"AUTH_INVALID_CREDENTIALS");
        var login=auth.login("ALICE",PASSWORD,"pc");var me=auth.me(access(login));
        assertThat(me.username()).isEqualTo("alice");assertThat(me.displayName()).isEqualTo("Alice");
        assertThat(auth.search(access(login),"ALICE")).containsExactly(me);
        assertThat(auth.search(access(login),"nobody")).isEmpty();
        assertThat(db.queryForObject("SELECT password_hash FROM users",String.class)).doesNotContain(PASSWORD);
        assertThat(db.queryForObject("SELECT refresh_token_hash FROM sessions",String.class)).isEqualTo(Tokens.hash(refresh(login)));
    }
    @Test void refreshRotatesAndRejectsReplayAndWrongDevice()throws Exception{
        register();var login=auth.login("alice",PASSWORD,"pc");
        assertCode(()->auth.refresh(refresh(login),"different"),"AUTH_CLIENT_TYPE_MISMATCH");
        var renewed=auth.refresh(refresh(login),"pc");
        assertThat(refresh(renewed)).isNotEqualTo(refresh(login));
        assertCode(()->auth.refresh(refresh(login),"pc"),"AUTH_REFRESH_REVOKED");
        assertThat(auth.me(access(renewed)).username()).isEqualTo("alice");
    }
    @Test void replacementAndLogoutInvalidateOldSession()throws Exception{
        register();var first=auth.login("alice",PASSWORD,"pc");var second=auth.login("alice",PASSWORD,"pc");
        assertThat(second.get("replacedExistingSession")).isEqualTo(true);
        assertCode(()->auth.me(access(first)),"AUTH_SESSION_EPOCH_STALE");
        assertCode(()->auth.refresh(refresh(first),"pc"),"AUTH_REFRESH_REVOKED");
        auth.logout(access(second));assertCode(()->auth.me(access(second)),"AUTH_SESSION_REVOKED");
        assertCode(()->auth.refresh(refresh(second),"pc"),"AUTH_REFRESH_REVOKED");
        assertThat(db.queryForList("SELECT reason FROM test_revocations",String.class)).containsExactlyInAnyOrder("REPLACED","LOGOUT");
    }
    @Test void replacementFailureRollsBackSessionAndEvent()throws Exception{
        register();var first=auth.login("alice",PASSWORD,"pc");eventMode.set(2);
        assertThatThrownBy(()->auth.login("alice",PASSWORD,"pc")).isInstanceOf(IllegalStateException.class);
        assertThat(auth.me(access(first)).username()).isEqualTo("alice");
        assertThat(db.queryForObject("SELECT session_epoch FROM sessions",Long.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM test_revocations",Integer.class)).isZero();
    }
    @Test void logoutFailureRollsBackSession()throws Exception{
        register();var login=auth.login("alice",PASSWORD,"pc");eventMode.set(1);
        assertThatThrownBy(()->auth.logout(access(login))).isInstanceOf(IllegalStateException.class);
        assertThat(auth.me(access(login)).username()).isEqualTo("alice");
    }
    @Test void concurrentRefreshHasOneWinner()throws Exception{
        register();var login=auth.login("alice",PASSWORD,"pc");var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<String> attempt=()->{start.await();try{auth.refresh(refresh(login),"pc");return "ok";}catch(ApiFailure e){return e.code;}};
            var a=pool.submit(attempt);var b=pool.submit(attempt);start.countDown();
            assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder("ok","AUTH_REFRESH_REVOKED");
        }
    }
    @Test void concurrentLoginKeepsOneSlotAndIncreasingEpoch()throws Exception{
        register();var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Map<String,Object>> attempt=()->{start.await();return auth.login("alice",PASSWORD,"pc");};
            var a=pool.submit(attempt);var b=pool.submit(attempt);start.countDown();a.get(15,TimeUnit.SECONDS);b.get(15,TimeUnit.SECONDS);
        }
        assertThat(db.queryForObject("SELECT count(*) FROM sessions",Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT session_epoch FROM sessions",Long.class)).isEqualTo(2);
    }
    @Test void expiredStoredSessionRejected()throws Exception{
        register();var login=auth.login("alice",PASSWORD,"pc");db.update("UPDATE sessions SET expires_at=now()-interval '1 second'");
        assertCode(()->auth.me(access(login)),"AUTH_SESSION_REVOKED");
    }
    @Test void missingEventAdapterFailsClosed()throws Exception{
        var factory=new org.springframework.beans.factory.support.DefaultListableBeanFactory();
        var isolated=new AuthService(context.getBean(UserMapper.class),context.getBean(SessionMapper.class),
                context.getBean(org.springframework.transaction.support.TransactionTemplate.class),config,factory.getBeanProvider(RevocationWriter.class));
        register();var first=isolated.login("alice",PASSWORD,"pc");
        assertThatThrownBy(()->isolated.login("alice",PASSWORD,"pc")).hasMessageContaining("writer is unavailable");
        assertThat(isolated.me(access(first)).username()).isEqualTo("alice");
    }
    @Test void realHttpValidationAndRegistration()throws Exception{
        int port=((ServletWebServerApplicationContext)context).getWebServer().getPort();
        var client=java.net.http.HttpClient.newHttpClient();
        var uri=java.net.URI.create("http://127.0.0.1:"+port+"/v1/auth/register");
        for(String body:List.of("{}","{\"username\":\"alice\",\"username\":\"other\"}","{} {}")){
            var req=java.net.http.HttpRequest.newBuilder(uri).header("Content-Type","application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build();
            var r=client.send(req,java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).isEqualTo(400);assertThat(r.body()).contains("VALIDATION_FAILED");
        }
        String body=new ObjectMapper().writeValueAsString(Map.of("username","alice","password",PASSWORD,"displayName","Alice"));
        var req=java.net.http.HttpRequest.newBuilder(uri).header("Content-Type","application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build();
        var r=client.send(req,java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(201);assertThat(r.body()).doesNotContain(PASSWORD,"passwordHash");
    }

    static int gatewayPort(){return ((ServletWebServerApplicationContext)gatewayContext).getWebServer().getPort();}
    static final class Listener implements java.net.http.WebSocket.Listener {
        final BlockingQueue<String> frames=new LinkedBlockingQueue<>();final StringBuilder text=new StringBuilder();
        public void onOpen(java.net.http.WebSocket socket){socket.request(1);}
        public CompletionStage<?> onText(java.net.http.WebSocket socket,CharSequence data,boolean last){
            text.append(data);if(last){frames.add(text.toString());text.setLength(0);}socket.request(1);return CompletableFuture.completedFuture(null);
        }
        public CompletionStage<?> onClose(java.net.http.WebSocket socket,int status,String reason){frames.add("CLOSED");return CompletableFuture.completedFuture(null);}
        public void onError(java.net.http.WebSocket socket,Throwable failure){frames.add("ERROR:"+failure.getClass().getSimpleName());}
        String next()throws Exception{String value=frames.poll(10,TimeUnit.SECONDS);assertThat(value).isNotNull();return value;}
    }
    static String frame(String type,Map<String,Object> payload)throws Exception{
        return new ObjectMapper().writeValueAsString(Map.of("protocolVersion","1.0","type",type,"requestId",UUID.randomUUID().toString(),"payload",payload));
    }
    @Test void gatewayBindingAndCommittedLogoutCloseConnection()throws Exception{
        register();var login=auth.login("alice",PASSWORD,"pc");Listener listener=new Listener();
        var socket=java.net.http.HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(java.net.URI.create("ws://127.0.0.1:"+gatewayPort()+"/v1/ws"),listener).get(10,TimeUnit.SECONDS);
        try{
            socket.sendText(frame("auth.bind",Map.of("accessToken",access(login))),true).join();
            assertThat(listener.next()).contains("auth.ack","bound");
            socket.sendText(frame("ping",Map.of()),true).join();assertThat(listener.next()).contains("pong");
            auth.logout(access(login));gatewayContext.getBean(io.github.milkychocolate.plugworldim.gateway.Gateway.class).reconcile();
            assertThat(listener.next()).contains("session.revoked");assertThat(listener.next()).isEqualTo("CLOSED");
        }finally{socket.abort();}
    }
    @Test void accessExpiryClosesSocketWithoutRevokingRefresh()throws Exception{
        register();var login=auth.login("alice",PASSWORD,"pc");
        var tokens=new Tokens(config.signingKey());var claims=tokens.parse(access(login));
        long now=java.time.Instant.now().getEpochSecond();
        String shortToken=tokens.sign(new Tokens.Claims(claims.userId(),claims.sessionId(),claims.clientType(),claims.epoch(),now,now+3));
        Listener listener=new Listener();
        var socket=java.net.http.HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(java.net.URI.create("ws://127.0.0.1:"+gatewayPort()+"/v1/ws"),listener).get(10,TimeUnit.SECONDS);
        try{
            socket.sendText(frame("auth.bind",Map.of("accessToken",shortToken)),true).join();
            assertThat(listener.next()).contains("auth.ack","bound");
            assertThat(listener.next()).isEqualTo("CLOSED");
            String refresh=(String)((Map<?,?>)login.get("tokens")).get("refreshToken");
            var renewed=auth.refresh(refresh,"pc");
            assertThat(auth.me(access(renewed)).username()).isEqualTo("alice");
        }finally{socket.abort();}
    }
    @Test void gatewayRejectsUnboundMessageAndQueryCredentials()throws Exception{
        Listener listener=new Listener();var client=java.net.http.HttpClient.newHttpClient();
        var socket=client.newWebSocketBuilder().buildAsync(java.net.URI.create("ws://127.0.0.1:"+gatewayPort()+"/v1/ws"),listener).get(10,TimeUnit.SECONDS);
        try{socket.sendText(frame("message.send",Map.of()),true).join();assertThat(listener.next()).contains("AUTH_REQUIRED","rejected");}
        finally{socket.abort();}
        assertThatThrownBy(()->client.newWebSocketBuilder().buildAsync(java.net.URI.create("ws://127.0.0.1:"+gatewayPort()+"/v1/ws?token=not-allowed"),new Listener()).get(10,TimeUnit.SECONDS))
                .hasCauseInstanceOf(java.net.http.WebSocketHandshakeException.class);
    }
    @Test void gatewayDatabaseRoleCannotReadCredentialsOrWrite()throws Exception{
        var gatewayDb=new JdbcTemplate(gatewayContext.getBean(DataSource.class));
        assertThat(gatewayDb.queryForObject("SELECT count(session_id) FROM sessions",Integer.class)).isZero();
        for(String sql:List.of("SELECT refresh_token_hash FROM sessions","SELECT password_hash FROM users","DELETE FROM sessions","CREATE TABLE forbidden(id int)"))
            assertThatThrownBy(()->gatewayDb.execute(sql)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void gatewayMapperReadsLatestJsonbRevocation()throws Exception{
        UUID user=UUID.randomUUID(),session=UUID.randomUUID();
        for(String reason:List.of("REPLACED","LOGOUT"))db.update("INSERT INTO user_sync_events(user_id,event_type,payload) VALUES(?,'session.revoked',?::jsonb)",
                user,new ObjectMapper().writeValueAsString(Map.of("sessionId",session.toString(),"reason",reason)));
        var mapper=gatewayContext.getBean(io.github.milkychocolate.plugworldim.gateway.persistence.GatewaySessionMapper.class);
        assertThat(mapper.findRevocationReason(user,session)).isEqualTo("LOGOUT");
        assertThat(mapper.findRevocationReason(user,UUID.randomUUID())).isNull();
    }
    @Test void queryFailureIsNotAnEmptySuccessfulResponse()throws Exception{
        register();var login=auth.login("alice",PASSWORD,"pc");
        int port=((ServletWebServerApplicationContext)context).getWebServer().getPort();
        db.execute("ALTER TABLE users RENAME TO unavailable_users");
        try{
            var req=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+port+"/v1/users/me"))
                    .header("Authorization","Bearer "+access(login)).GET().build();
            var response=java.net.http.HttpClient.newHttpClient().send(req,java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.body()).doesNotContain(PASSWORD,access(login),"password_hash","SQLException");
        }finally{db.execute("ALTER TABLE unavailable_users RENAME TO users");}
    }
    @Test void gatewayForwardsLoginAndUserQuery()throws Exception{
        register();var client=java.net.http.HttpClient.newHttpClient();String base="http://127.0.0.1:"+gatewayPort();
        String body=new ObjectMapper().writeValueAsString(Map.of("username","alice","password",PASSWORD,"clientType","DESKTOP","deviceId","pc","clientVersion","test","protocolVersion","1"));
        var req=java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/v1/auth/login")).header("Content-Type","application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build();
        var response=client.send(req,java.net.http.HttpResponse.BodyHandlers.ofString());assertThat(response.statusCode()).isEqualTo(200);
        String token=new ObjectMapper().readTree(response.body()).path("tokens").path("accessToken").asText();
        var me=java.net.http.HttpRequest.newBuilder(java.net.URI.create(base+"/v1/users/me")).header("Authorization","Bearer "+token).GET().build();
        var result=client.send(me,java.net.http.HttpResponse.BodyHandlers.ofString());assertThat(result.statusCode()).isEqualTo(200);assertThat(result.body()).contains("alice").doesNotContain("passwordHash");
    }
}
