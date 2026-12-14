package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.Social;
import io.github.milkychocolate.plugworldim.core.im.SocialHttp;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

/** Formal DDL and actual default Core/Gateway entry points. */
class SocialDefaultEntryTest {
    @TempDir Path directory;
    @Test void gatewayRoutesFriendsToDefaultCore() throws Exception {
        try(var pg=EmbeddedPostgres.builder().setPort(0).start()) {
            var file=ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),"postgresUser","postgres","postgresDatabase","postgres"));
            var config=Config.read(file.toString());
            try(var core=Main.application(ServiceRole.CORE,config,0).run()) {
                assertThat(core.getBean(Social.class)).isNotNull();
                assertThat(core.getBean(SocialHttp.class)).isNotNull();
                var ds=core.getBean(javax.sql.DataSource.class);
                Path root=Path.of("").toAbsolutePath();
                while(root!=null&&!Files.isRegularFile(root.resolve("contracts/database/migrations/0001_im.up.sql")))root=root.getParent();
                assertThat(root).isNotNull();
                try(var connection=ds.getConnection()) {
                    connection.setAutoCommit(false);
                    for(String script:List.of("0001_im.up.sql","0002_group_operations.up.sql"))
                        org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,
                            new org.springframework.core.io.FileSystemResource(root.resolve("contracts/database/migrations").resolve(script)));
                    connection.commit();
                }
                var auth=core.getBean(AuthService.class);
                var alice=auth.register("alice","a-secure-test-password","Alice");
                var bob=auth.register("bob","a-secure-test-password","Bob");
                var login=auth.login("alice","a-secure-test-password","pc");
                String token=(String)((Map<?,?>)login.get("tokens")).get("accessToken");
                int corePort=((ServletWebServerApplicationContext)core).getWebServer().getPort();
                var gatewayConfig=Config.read(ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),
                    "postgresUser","postgres","postgresDatabase","postgres","coreUrl","http://127.0.0.1:"+corePort)).toString());
                try(var gateway=Main.application(ServiceRole.GATEWAY,gatewayConfig,0).run();var client=HttpClient.newHttpClient()) {
                    assertThatThrownBy(()->gateway.getBean(Social.class)).isInstanceOf(org.springframework.beans.BeansException.class);
                    String base="http://127.0.0.1:"+((ServletWebServerApplicationContext)gateway).getWebServer().getPort();
                    var request=HttpRequest.newBuilder(URI.create(base+"/v1/friends/"+bob.userId()))
                            .header("Authorization","Bearer "+token).PUT(HttpRequest.BodyPublishers.noBody()).build();
                    assertThat(client.send(request,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(201);
                    assertThat(client.send(request,HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
                    var list=client.send(HttpRequest.newBuilder(URI.create(base+"/v1/friends"))
                            .header("Authorization","Bearer "+token).GET().build(),HttpResponse.BodyHandlers.ofString());
                    assertThat(list.statusCode()).isEqualTo(200);
                    assertThat(new ObjectMapper().readTree(list.body()).path("friends").size()).isEqualTo(1);
                    var db=new JdbcTemplate(ds);
                    assertThat(db.queryForObject("SELECT count(*) FROM friendships",Integer.class)).isEqualTo(1);
                    assertThat(db.queryForObject("SELECT count(*) FROM user_sync_events",Integer.class)).isEqualTo(4);
                }
            }
        }
    }
}
