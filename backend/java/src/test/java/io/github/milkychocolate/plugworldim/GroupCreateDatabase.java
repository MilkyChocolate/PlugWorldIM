package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.*;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.Social;
import io.github.milkychocolate.plugworldim.core.im.Groups;
import io.github.milkychocolate.plugworldim.core.persistence.*;
import io.github.milkychocolate.plugworldim.persistence.UuidTypeHandler;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.ibatis.session.LocalCacheScope;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Private cluster, formal migration tooling and a real restricted LOGIN; no shared fixture state. */
final class GroupCreateDatabase implements AutoCloseable {
    final EmbeddedPostgres pg;
    final Path root;
    final JdbcTemplate admin;
    final Social social;
    final Config config;
    final Groups groups;
    final AuthService auth;
    final JdbcTemplate core;
    final TransactionTemplate transaction;
    final javax.sql.DataSource coreSource;
    private final String corePassword = Tokens.random(), migratorPassword = Tokens.random(), gatewayPassword = Tokens.random();

    GroupCreateDatabase(Path directory) throws Exception {
        Path found = Path.of("").toAbsolutePath();
        while (found != null && !Files.isRegularFile(found.resolve("contracts/database/migrate.py"))) found = found.getParent();
        if (found == null) throw new IllegalStateException("Formal migration bundle required");
        root = found;
        pg = EmbeddedPostgres.builder().setPort(0).start();
        try {
            var bootstrap = new JdbcTemplate(pg.getPostgresDatabase());
            assertThat(bootstrap.queryForObject("SHOW server_version_num", Integer.class) / 10000).isEqualTo(16);
            bootstrap.execute("CREATE DATABASE group_create_test");
            admin = new JdbcTemplate(source("postgres", ""));
            provision("postgres", "", "contracts/database/provision_roles.py", "bootstrap", "--confirm-database", "group_create_test", "--role-prefix", "pwim_group_create");
            provision("pwim_group_create_migrator", migratorPassword, "contracts/database/migrate.py", "--directory", root.resolve("contracts/database/migrations").toString());
            provision("postgres", "", "contracts/database/provision_roles.py", "grant", "--confirm-database", "group_create_test", "--role-prefix", "pwim_group_create");
            var dataSource = source("pwim_group_create_core", corePassword);
            coreSource=dataSource; core=new JdbcTemplate(dataSource);
            assertThat(new JdbcTemplate(dataSource).queryForObject("SELECT current_user", String.class)).isEqualTo("pwim_group_create_core");
            config = Config.read(ConfigTest.write(directory, Map.of("postgresPort", pg.getPort(), "postgresUser", "pwim_group_create_core", "postgresDatabase", "group_create_test")).toString());
            var settings = new org.apache.ibatis.session.Configuration();
            settings.setLocalCacheScope(LocalCacheScope.STATEMENT); settings.setCacheEnabled(false);
            settings.setDefaultStatementTimeout(10); settings.getTypeHandlerRegistry().register(UuidTypeHandler.class);
            var factory = new SqlSessionFactoryBean(); factory.setDataSource(dataSource); factory.setConfiguration(settings);
            factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath*:mappers/core/*.xml"));
            var template = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
            transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            var registry = new DefaultListableBeanFactory();
            auth = new AuthService(template.getMapper(UserMapper.class), template.getMapper(SessionMapper.class), transaction, config, registry.getBeanProvider(RevocationWriter.class));
            social = new Social(template.getMapper(FriendMapper.class), auth, transaction);
            groups = new Groups(template.getMapper(GroupMapper.class), auth, transaction);
        } catch (Exception | Error failure) { pg.close(); throw failure; }
    }

    private PGSimpleDataSource source(String user, String password) {
        var source = new PGSimpleDataSource(); source.setServerNames(new String[]{"127.0.0.1"});
        source.setPortNumbers(new int[]{pg.getPort()}); source.setDatabaseName("group_create_test");
        source.setUser(user); source.setPassword(password); source.setSocketTimeout(15);
        source.setApplicationName("pwim-group-create-test"); return source;
    }

    private void provision(String user, String password, String... arguments) throws Exception {
        var command = new ArrayList<String>(); command.add(System.getenv().getOrDefault("PWIM_GROUP_PYTHON", "python")); command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
        var env = builder.environment(); env.keySet().removeIf(k -> k.startsWith("PG") || k.startsWith("PWIM_"));
        env.put("PGHOST", "127.0.0.1"); env.put("PGPORT", Integer.toString(pg.getPort()));
        env.put("PGDATABASE", "group_create_test"); env.put("PGUSER", user); env.put("PGPASSWORD", password);
        String psql = System.getenv("PWIM_GROUP_PSQL"); if (psql != null && !psql.isBlank()) env.put("PSQL", psql);
        env.put("PWIM_CORE_PASSWORD", corePassword); env.put("PWIM_MIGRATOR_PASSWORD", migratorPassword); env.put("PWIM_GATEWAY_PASSWORD", gatewayPassword);
        var process = builder.start();
        if (!process.waitFor(180, TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IllegalStateException("Formal database setup timed out"); }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.exitValue() != 0) throw new IllegalStateException("Formal database setup failed: " + output);
    }

    String seed(UUID user, String username) throws Exception {
        admin.update("INSERT INTO users(user_id,username,display_name,password_hash) VALUES(?,?,?,'not-a-real-password-hash')", user, username, username.toUpperCase(Locale.ROOT));
        UUID session = UUID.randomUUID(); long now = Instant.now().getEpochSecond();
        admin.update("INSERT INTO sessions(user_id,client_type,session_id,session_epoch,refresh_token_hash,status,device_id,expires_at) VALUES(?,'DESKTOP',?,1,?,'ACTIVE','test-device',now()+interval '1 hour')", user, session, Tokens.random());
        return token(user, session, now, now + 900);
    }

    String token(UUID user, UUID session, long issued, long expires) throws Exception {
        return new Tokens(config.signingKey()).sign(new Tokens.Claims(user.toString(), session.toString(), "DESKTOP", 1, issued, expires));
    }
    int count(String table) { return admin.queryForObject("SELECT count(*) FROM " + table, Integer.class); }
    void clear() {
        admin.execute("TRUNCATE group_operation_receipts,user_sync_events,outbox_events,messages,conversation_members,friendships,conversations,sessions,users");
    }
    void friend(String token, UUID target) {
        social.add(token,target);
        admin.execute("DELETE FROM user_sync_events");
    }
    int groupCount() { return admin.queryForObject("SELECT count(*) FROM conversations WHERE kind='GROUP'",Integer.class); }
    void noGroupWrites() {
        assertThat(groupCount()).isZero(); assertThat(count("group_operation_receipts")).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM conversation_members m JOIN conversations c USING(conversation_id) WHERE c.kind='GROUP'",Integer.class)).isZero();
        assertThat(count("user_sync_events")).isZero(); assertThat(count("outbox_events")).isZero();
    }
    String faultTable;
    void fail(String stage) {
        faultTable=switch(stage) {case "conversation"->"conversations";case "member"->"conversation_members";
            case "receipt","commit"->"group_operation_receipts";default->"user_sync_events";};
        String condition=switch(stage) {
            case "conversation"->"NEW.kind='GROUP'";
            case "member"->"NEW.role='MEMBER'";
            case "conversation-event"->"NEW.event_type='conversation.changed'";
            case "membership-event"->"NEW.event_type='membership.changed'";
            case "second-recipient"->"NEW.user_id='80000000-0000-0000-0000-000000000000'::uuid";
            default->"true";
        };
        admin.execute("CREATE FUNCTION public.group_create_fault() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF "+condition+
                " THEN RAISE EXCEPTION 'injected isolated group failure'; END IF; RETURN NEW; END $$");
        if(stage.equals("commit"))
            admin.execute("CREATE CONSTRAINT TRIGGER group_create_fault AFTER INSERT ON "+faultTable+
                    " DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION public.group_create_fault()");
        else admin.execute("CREATE TRIGGER group_create_fault BEFORE INSERT ON "+faultTable+" FOR EACH ROW EXECUTE FUNCTION public.group_create_fault()");
    }
    void removeFault() {
        if(faultTable!=null) {
            admin.execute("DROP TRIGGER group_create_fault ON "+faultTable);
            admin.execute("DROP FUNCTION public.group_create_fault()"); faultTable=null;
        }
    }
    void awaitBlocked(int required) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(System.nanoTime()<deadline) {
            if(admin.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE usename='pwim_group_create_core' AND wait_event_type='Lock'",Integer.class)>=required) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Group creation did not reach the PostgreSQL user lock");
    }
    void noWrites() { for (String table : List.of("friendships", "conversations", "conversation_members", "user_sync_events", "outbox_events")) assertThat(count(table)).as(table).isZero(); }
    @Override public void close() throws Exception { pg.close(); }
}
