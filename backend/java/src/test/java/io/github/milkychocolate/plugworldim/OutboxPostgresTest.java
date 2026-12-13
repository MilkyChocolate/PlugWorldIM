package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.core.im.SessionOutbox;
import io.github.milkychocolate.plugworldim.core.im.TransactionalSessionOutbox;
import io.github.milkychocolate.plugworldim.persistence.UuidTypeHandler;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Real isolated PostgreSQL and production XML. Fixture schema is not the deployment migration. */
class OutboxPostgresTest {
    static EmbeddedPostgres pg;
    static JdbcTemplate db;
    static SqlSessionTemplate sessions;
    static TransactionTemplate tx;
    static TransactionalSessionOutbox writer;
    static final UUID USER = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    static final UUID SESSION = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

    @BeforeAll static void start() throws Exception {
        pg = EmbeddedPostgres.builder().setPort(0).start();
        try {
            var ds = pg.getPostgresDatabase(); db = new JdbcTemplate(ds);
            db.execute("CREATE TABLE users(user_id uuid PRIMARY KEY)");
            db.execute("CREATE TABLE sessions(session_id uuid PRIMARY KEY,status text NOT NULL)");
            db.execute("CREATE TABLE outbox_events(event_id uuid PRIMARY KEY,aggregate_type text NOT NULL,aggregate_id uuid NOT NULL,event_type text NOT NULL,payload jsonb NOT NULL,published_at timestamptz)");
            db.execute("CREATE TABLE user_sync_events(user_id uuid REFERENCES users,cursor_id bigint GENERATED ALWAYS AS IDENTITY,event_type text NOT NULL,payload jsonb NOT NULL,PRIMARY KEY(user_id,cursor_id))");
            var settings = new org.apache.ibatis.session.Configuration();
            settings.getTypeHandlerRegistry().register(UuidTypeHandler.class);
            settings.setCacheEnabled(false);
            settings.setLocalCacheScope(org.apache.ibatis.session.LocalCacheScope.STATEMENT);
            var factory = new SqlSessionFactoryBean(); factory.setDataSource(ds); factory.setConfiguration(settings);
            factory.setMapperLocations(new ClassPathResource("mappers/core/OutboxMapper.xml"));
            sessions = new SqlSessionTemplate(factory.getObject());
            var manager = new DataSourceTransactionManager(ds); tx = new TransactionTemplate(manager);
            writer = new TransactionalSessionOutbox(sessions, manager);
        } catch (Exception failure) { pg.close(); throw failure; }
    }
    @AfterAll static void stop() throws Exception { if (pg != null) pg.close(); }
    @BeforeEach void reset() {
        db.execute("TRUNCATE user_sync_events,outbox_events,sessions,users");
        db.update("INSERT INTO users VALUES(?)", USER);
        db.update("INSERT INTO sessions VALUES(?,'ACTIVE')", SESSION);
    }
    static SessionOutbox.Revocation event(UUID id, UUID user) {
        return new SessionOutbox.Revocation(id,user,SESSION,SessionOutbox.Reason.LOGOUT);
    }
    static void revoke() { db.update("UPDATE sessions SET status='REVOKED' WHERE session_id=?",SESSION); }
    static int count(String table) { return db.queryForObject("SELECT count(*) FROM " + table,Integer.class); }
    static void unchanged() {
        assertThat(db.queryForObject("SELECT status FROM sessions",String.class)).isEqualTo("ACTIVE");
        assertThat(count("user_sync_events")).isZero();
    }
    @Test void sameTransactionCommitsBothEventsAndSession() {
        tx.executeWithoutResult(s -> { revoke(); writer.enqueue(UUID.randomUUID(),USER,SESSION,"LOGOUT"); });
        assertThat(count("outbox_events")).isEqualTo(1); assertThat(count("user_sync_events")).isEqualTo(1);
        assertThat(db.queryForObject("SELECT status FROM sessions",String.class)).isEqualTo("REVOKED");
        assertThat(db.queryForObject("SELECT payload->>'sessionId' FROM outbox_events",String.class)).isEqualTo(SESSION.toString());
        assertThat(db.queryForObject("SELECT payload->>'reason' FROM user_sync_events",String.class)).isEqualTo("LOGOUT");
        assertThat(db.queryForObject("SELECT published_at IS NULL FROM outbox_events",Boolean.class)).isTrue();
    }
    @Test void outsideTransactionRejectedWithoutWrites() {
        assertThatThrownBy(() -> writer.enqueueRevocation(event(UUID.randomUUID(),USER)))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        unchanged(); assertThat(count("outbox_events")).isZero();
    }
    @Test void firstInsertFailureRollsBackSession() {
        var id = UUID.randomUUID(); tx.executeWithoutResult(s -> writer.enqueueRevocation(event(id,USER)));
        db.execute("DELETE FROM user_sync_events");
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> { revoke(); writer.enqueueRevocation(event(id,USER)); }))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        unchanged(); assertThat(count("outbox_events")).isEqualTo(1);
    }
    @Test void secondInsertFailureRollsBackFirstInsertAndSession() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> { revoke(); writer.enqueueRevocation(event(UUID.randomUUID(),UUID.randomUUID())); }))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        unchanged(); assertThat(count("outbox_events")).isZero();
    }
    @Test void caughtWriteFailureStillMarksOuterTransactionRollbackOnly() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            revoke();
            try { writer.enqueueRevocation(event(UUID.randomUUID(),UUID.randomUUID())); }
            catch (org.springframework.dao.DataAccessException expected) { /* Verify caller cannot commit after swallowing failure. */ }
        })).isInstanceOf(org.springframework.transaction.UnexpectedRollbackException.class);
        unchanged(); assertThat(count("outbox_events")).isZero();
    }
    @Test void outerFailureRollsBackSuccessfulEnqueue() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            revoke(); writer.enqueueRevocation(event(UUID.randomUUID(),USER)); throw new IllegalStateException("injected outer failure");
        })).isInstanceOf(IllegalStateException.class);
        unchanged(); assertThat(count("outbox_events")).isZero();
    }
    @Test void wrongDataSourceRejectedAtConstruction() {
        assertThatThrownBy(() -> new TransactionalSessionOutbox(sessions,new DataSourceTransactionManager(pg.getPostgresDatabase())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("share a DataSource");
    }
}
