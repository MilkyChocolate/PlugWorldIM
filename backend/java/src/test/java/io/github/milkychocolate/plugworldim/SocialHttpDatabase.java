package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.*;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.Social;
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
final class SocialHttpDatabase implements AutoCloseable {
    final EmbeddedPostgres pg;
    final Path root;
    final JdbcTemplate admin;
    final Social social;
    final Config config;
    private final String corePassword = Tokens.random(), migratorPassword = Tokens.random(), gatewayPassword = Tokens.random();

    SocialHttpDatabase(Path directory) throws Exception {
        Path found = Path.of("").toAbsolutePath();
        while (found != null && !Files.isRegularFile(found.resolve("contracts/database/migrate.py"))) found = found.getParent();
        if (found == null) throw new IllegalStateException("Formal migration bundle required");
        root = found;
        pg = EmbeddedPostgres.builder().setPort(0).start();
        try {
            var bootstrap = new JdbcTemplate(pg.getPostgresDatabase());
            assertThat(bootstrap.queryForObject("SHOW server_version_num", Integer.class) / 10000).isEqualTo(16);
            bootstrap.execute("CREATE DATABASE social_http_test");
            admin = new JdbcTemplate(source("postgres", ""));
            provision("postgres", "", "contracts/database/provision_roles.py", "bootstrap", "--confirm-database", "social_http_test", "--role-prefix", "pwim_social_http");
            provision("pwim_social_http_migrator", migratorPassword, "contracts/database/migrate.py", "--directory", root.resolve("contracts/database/migrations").toString());
            provision("postgres", "", "contracts/database/provision_roles.py", "grant", "--confirm-database", "social_http_test", "--role-prefix", "pwim_social_http");
            var dataSource = source("pwim_social_http_core", corePassword);
            assertThat(new JdbcTemplate(dataSource).queryForObject("SELECT current_user", String.class)).isEqualTo("pwim_social_http_core");
            config = Config.read(ConfigTest.write(directory, Map.of("postgresPort", pg.getPort(), "postgresUser", "pwim_social_http_core", "postgresDatabase", "social_http_test")).toString());
            var settings = new org.apache.ibatis.session.Configuration();
            settings.setLocalCacheScope(LocalCacheScope.STATEMENT); settings.setCacheEnabled(false);
            settings.setDefaultStatementTimeout(10); settings.getTypeHandlerRegistry().register(UuidTypeHandler.class);
            var factory = new SqlSessionFactoryBean(); factory.setDataSource(dataSource); factory.setConfiguration(settings);
            factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath*:mappers/core/*.xml"));
            var template = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            var registry = new DefaultListableBeanFactory();
            var auth = new AuthService(template.getMapper(UserMapper.class), template.getMapper(SessionMapper.class), transaction, config, registry.getBeanProvider(RevocationWriter.class));
            social = new Social(template.getMapper(FriendMapper.class), auth, transaction);
        } catch (Exception | Error failure) { pg.close(); throw failure; }
    }

    private PGSimpleDataSource source(String user, String password) {
        var source = new PGSimpleDataSource(); source.setServerNames(new String[]{"127.0.0.1"});
        source.setPortNumbers(new int[]{pg.getPort()}); source.setDatabaseName("social_http_test");
        source.setUser(user); source.setPassword(password); source.setSocketTimeout(15);
        source.setApplicationName("pwim-social-http-test"); return source;
    }

    private void provision(String user, String password, String... arguments) throws Exception {
        var command = new ArrayList<String>(); command.add(System.getenv().getOrDefault("PWIM_SOCIAL_PYTHON", "python")); command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
        var env = builder.environment(); env.keySet().removeIf(k -> k.startsWith("PG") || k.startsWith("PWIM_"));
        env.put("PGHOST", "127.0.0.1"); env.put("PGPORT", Integer.toString(pg.getPort()));
        env.put("PGDATABASE", "social_http_test"); env.put("PGUSER", user); env.put("PGPASSWORD", password);
        String psql = System.getenv("PWIM_SOCIAL_PSQL"); if (psql != null && !psql.isBlank()) env.put("PSQL", psql);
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
    void noWrites() { for (String table : List.of("friendships", "conversations", "conversation_members", "user_sync_events", "outbox_events")) assertThat(count(table)).as(table).isZero(); }
    @Override public void close() throws Exception { pg.close(); }
}
