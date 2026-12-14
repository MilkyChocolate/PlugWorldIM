package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.RevocationWriter;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.TransactionalSessionOutbox;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

/** Default Core entry, formal DDL and real HTTP; no manually imported Outbox configuration. */
class CoreOutboxWiringTest {
    @TempDir Path directory;
    final ObjectMapper json = new ObjectMapper();
    String base;
    HttpClient client;
    HttpResponse<String> post(String path, Object body, String token) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(base+path)).header("Content-Type","application/json");
        if(token!=null)request.header("Authorization","Bearer "+token);
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    String login() throws Exception {
        var response=post("/v1/auth/login",Map.of("username","alice","password","a-secure-test-password",
                "clientType","DESKTOP","deviceId","pc","clientVersion","test","protocolVersion","1"),null);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).path("tokens").path("accessToken").asText();
    }
    int me(String token) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base+"/v1/users/me")).header("Authorization","Bearer "+token).GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode();
    }
    static void migrate(DataSource ds) throws Exception {
        Path root=Path.of("").toAbsolutePath();
        while(root!=null&&!Files.isRegularFile(root.resolve("contracts/database/migrations/0001_im.up.sql")))root=root.getParent();
        assertThat(root).as("formal migration directory").isNotNull();
        try(var connection=ds.getConnection()) {
            connection.setAutoCommit(false);
            for(String script:List.of("0001_im.up.sql","0002_group_operations.up.sql"))
                org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,new org.springframework.core.io.FileSystemResource(root.resolve("contracts/database/migrations").resolve(script)));
            connection.commit();
        }
    }

    @Test void defaultCoreCommitsEventsAndRollsBackBothInsertFailures() throws Exception {
        try(var pg=EmbeddedPostgres.builder().setPort(0).start();var http=HttpClient.newHttpClient()) {
            client=http;
            var file=ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),"postgresUser","postgres","postgresDatabase","postgres"));
            try(var context=Main.application(ServiceRole.CORE,Config.read(file.toString()),0).run()) {
                assertThat(context.getBean(RevocationWriter.class)).isInstanceOf(TransactionalSessionOutbox.class);
                base="http://127.0.0.1:"+((ServletWebServerApplicationContext)context).getWebServer().getPort();
                var ds=context.getBean(DataSource.class);var db=new JdbcTemplate(ds);
                migrate(ds);
                assertThat(post("/v1/auth/register",Map.of("username","alice","password","a-secure-test-password","displayName","Alice"),null).statusCode()).isEqualTo(201);
                String first=login(),second=login();
                assertThat(me(first)).isEqualTo(401);
                assertThat(post("/v1/auth/logout",Map.of(),second).statusCode()).isEqualTo(204);
                assertThat(me(second)).isEqualTo(401);
                for(String table:List.of("outbox_events","user_sync_events"))
                    assertThat(db.queryForList("SELECT payload->>'reason' FROM "+table,String.class)).containsExactlyInAnyOrder("REPLACED","LOGOUT");
                assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL",Integer.class)).isEqualTo(2);
                String current=login();
                for(String table:List.of("outbox_events","user_sync_events")) {
                    db.execute("ALTER TABLE "+table+" ADD CONSTRAINT reject_test_event CHECK(event_type <> 'session.revoked') NOT VALID");
                    try {
                        assertThat(post("/v1/auth/logout",Map.of(),current).statusCode()).isEqualTo(500);
                        assertThat(me(current)).isEqualTo(200);
                        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events",Integer.class)).isEqualTo(2);
                        assertThat(db.queryForObject("SELECT count(*) FROM user_sync_events",Integer.class)).isEqualTo(2);
                    } finally { db.execute("ALTER TABLE "+table+" DROP CONSTRAINT reject_test_event"); }
                }
            }
        }
    }
}
