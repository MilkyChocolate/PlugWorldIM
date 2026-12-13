package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.RevocationWriter;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.OutboxConfiguration;
import io.github.milkychocolate.plugworldim.core.im.TransactionalSessionOutbox;
import io.github.milkychocolate.plugworldim.core.im.RevocationPublisher;
import io.github.milkychocolate.plugworldim.core.im.SpringRevocationTransactions;
import java.time.Duration;
import java.util.ArrayList;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

/** Real AuthService and writer against the checked-in IM schema; transport is captured below. */
class OutboxAuthPostgresTest {
    @TempDir static Path directory;
    static EmbeddedPostgres pg;
    static ConfigurableApplicationContext context;
    static JdbcTemplate db;
    static AuthService auth;
    @BeforeAll static void start() throws Exception {
        pg = EmbeddedPostgres.builder().setPort(0).start();
        try {
            var file = ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),"postgresUser","postgres","postgresDatabase","postgres"));
            var app = Main.application(ServiceRole.CORE,Config.read(file.toString()),0);
            app.addPrimarySources(List.of(OutboxConfiguration.class));
            context = app.run(); auth = context.getBean(AuthService.class);
            db = new JdbcTemplate(context.getBean(DataSource.class));
            Path root = Path.of("").toAbsolutePath();
            while (root != null && !java.nio.file.Files.isRegularFile(root.resolve("contracts/database/migrations/0001_im.up.sql"))) {
                root = root.getParent();
            }
            if (root == null) throw new IllegalStateException("Checked-in IM migration scripts are required");
            try (var connection = context.getBean(DataSource.class).getConnection()) {
                connection.setAutoCommit(false);
                for (String script : List.of("0001_im.up.sql", "0002_group_operations.up.sql")) {
                    org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection,
                        new org.springframework.core.io.FileSystemResource(root.resolve("contracts/database/migrations").resolve(script)));
                }
                connection.commit();
            }
        } catch (Exception failure) { if(context!=null)context.close();pg.close();throw failure; }
    }
    @AfterAll static void stop() throws Exception { try { if(context!=null)context.close(); } finally { if(pg!=null)pg.close(); } }
    @BeforeEach void clean() { db.execute("TRUNCATE group_operation_receipts,user_sync_events,outbox_events,messages,conversation_members,friendships,conversations,sessions,users"); auth.register("Alice","a-secure-test-password","Alice"); }
    static String token(Map<String,Object> login) { return (String)((Map<?,?>)login.get("tokens")).get("accessToken"); }
    // Capture the transport boundary here. Real NATS delivery is tested in tests/outbox.
    static class CapturingTransport implements RevocationPublisher.Transport {
        final List<String> sent = new ArrayList<>();
        boolean failFlush;
        public void publish(String subject, byte[] data) {
            assertThat(subject).isEqualTo("session.revoked");
            sent.add(new String(data, StandardCharsets.UTF_8));
        }
        public void flush(Duration timeout) throws TimeoutException {
            assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NOT NULL", Integer.class)).isZero();
            if (failFlush) throw new TimeoutException("injected transport timeout");
        }
    }
    @Test void committedAuthenticationEventsArePublishedThroughSpringAdapter() throws Exception {
        auth.login("alice","a-secure-test-password","pc");
        var second = auth.login("alice","a-secure-test-password","pc");
        auth.logout(token(second));
        var transport = new CapturingTransport();
        var publisher = new RevocationPublisher(context.getBean(SpringRevocationTransactions.class), transport);
        assertThat(publisher.publishBatch()).isEqualTo(2);
        assertThat(transport.sent).hasSize(2);
        assertThat(String.join(" ",transport.sent)).contains("REPLACED","LOGOUT");
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NOT NULL AND attempts=1",Integer.class)).isEqualTo(2);
        assertThat(publisher.publishBatch()).isZero();
    }
    @Test void failedPublicationRetainsRevocationAndCanRetry() throws Exception {
        var login = auth.login("alice","a-secure-test-password","pc");
        auth.logout(token(login));
        var transport = new CapturingTransport();
        transport.failFlush = true;
        var publisher = new RevocationPublisher(context.getBean(SpringRevocationTransactions.class), transport);
        assertThatThrownBy(publisher::publishBatch).hasCauseInstanceOf(TimeoutException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL AND attempts=0",Integer.class)).isEqualTo(1);
        assertThatThrownBy(() -> auth.me(token(login))).isInstanceOf(ApiFailure.class);
        transport.failFlush = false;
        assertThat(publisher.publishBatch()).isEqualTo(1);
        assertThat(transport.sent).hasSize(2);
    }
    @Test void replacementAndLogoutUseProductionWriter() throws Exception {
        assertThat(context.getBean(RevocationWriter.class)).isInstanceOf(TransactionalSessionOutbox.class);
        var first = auth.login("alice","a-secure-test-password","pc");
        var second = auth.login("alice","a-secure-test-password","pc");
        assertThatThrownBy(() -> auth.me(token(first))).isInstanceOf(ApiFailure.class);
        auth.logout(token(second));
        assertThat(db.queryForList("SELECT payload->>'reason' FROM outbox_events",String.class)).containsExactlyInAnyOrder("REPLACED","LOGOUT");
        assertThat(db.queryForList("SELECT payload->>'reason' FROM user_sync_events",String.class)).containsExactlyInAnyOrder("REPLACED","LOGOUT");
        assertThatThrownBy(() -> auth.me(token(second))).isInstanceOf(ApiFailure.class);
    }
    @Test void productionFirstInsertFailureKeepsOldLoginValid() throws Exception {
        var first = auth.login("alice","a-secure-test-password","pc");
        db.execute("ALTER TABLE outbox_events ADD CONSTRAINT injected_failure CHECK (event_type <> 'session.revoked')");
        try {
            assertThatThrownBy(() -> auth.login("alice","a-secure-test-password","pc")).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(auth.me(token(first)).username()).isEqualTo("alice");
            assertThat(db.queryForObject("SELECT count(*) FROM user_sync_events",Integer.class)).isZero();
        } finally { db.execute("ALTER TABLE outbox_events DROP CONSTRAINT injected_failure"); }
    }
    @Test void productionSecondInsertFailureRollsBackLogoutAndOutbox() throws Exception {
        var first = auth.login("alice","a-secure-test-password","pc");
        db.execute("ALTER TABLE user_sync_events ADD CONSTRAINT injected_failure CHECK (event_type <> 'session.revoked')");
        try {
            assertThatThrownBy(() -> auth.logout(token(first))).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(auth.me(token(first)).username()).isEqualTo("alice");
            assertThat(db.queryForObject("SELECT count(*) FROM outbox_events",Integer.class)).isZero();
        } finally { db.execute("ALTER TABLE user_sync_events DROP CONSTRAINT injected_failure"); }
    }
}
