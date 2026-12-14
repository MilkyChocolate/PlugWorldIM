package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Isolated PG16, formal provisioning/migrations, real restricted LOGIN, production XML and Spring transactions. */
class SocialPostgresTest {
    @TempDir static Path directory;
    static EmbeddedPostgres pg;
    static Path root;
    static JdbcTemplate admin, core;
    static DataSource source;
    static AuthService auth;
    static Social social;
    static TransactionTemplate transaction;
    static Config config;
    static String aliceToken, bobToken, charlieToken;
    static final UUID ALICE=UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
    static final UUID BOB=UUID.fromString("80000000-0000-0000-0000-000000000000");
    static final UUID CHARLIE=UUID.fromString("00000000-0000-0000-0000-000000000001");
    static String corePassword, migratorPassword, gatewayPassword;

    @BeforeAll static void start() throws Exception {
        root=Path.of("").toAbsolutePath();
        while(root!=null&&!Files.isRegularFile(root.resolve("contracts/database/migrate.py"))) root=root.getParent();
        if(root==null) throw new IllegalStateException("Formal migration bundle required");
        pg=EmbeddedPostgres.builder().setPort(0).start();
        try {
            admin=new JdbcTemplate(pg.getPostgresDatabase());
            assertThat(admin.queryForObject("SHOW server_version_num",Integer.class)/10000).isEqualTo(16);
            admin.execute("CREATE DATABASE social_test");
            PGSimpleDataSource administrative=dataSource("postgres", "");
            admin=new JdbcTemplate(administrative);
            corePassword=Tokens.random(); migratorPassword=Tokens.random(); gatewayPassword=Tokens.random();
            python("postgres","", "contracts/database/provision_roles.py","bootstrap","--confirm-database","social_test","--role-prefix","pwim_social");
            python("pwim_social_migrator",migratorPassword,"contracts/database/migrate.py","--directory",root.resolve("contracts/database/migrations").toString());
            python("postgres","", "contracts/database/provision_roles.py","grant","--confirm-database","social_test","--role-prefix","pwim_social");
            source=dataSource("pwim_social_core",corePassword); core=new JdbcTemplate(source);
            assertThat(core.queryForObject("SELECT current_user",String.class)).isEqualTo("pwim_social_core");
            config=Config.read(ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),"postgresUser","pwim_social_core","postgresDatabase","social_test")).toString());
            var settings=new org.apache.ibatis.session.Configuration();
            settings.setLocalCacheScope(LocalCacheScope.STATEMENT); settings.setCacheEnabled(false);
            settings.setDefaultStatementTimeout(10); settings.getTypeHandlerRegistry().register(UuidTypeHandler.class);
            var factory=new SqlSessionFactoryBean(); factory.setDataSource(source); factory.setConfiguration(settings);
            factory.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath*:mappers/core/*.xml"));
            var template=new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
            transaction=new TransactionTemplate(new DataSourceTransactionManager(source));
            var registry=new DefaultListableBeanFactory();
            auth=new AuthService(template.getMapper(UserMapper.class),template.getMapper(SessionMapper.class),transaction,config,registry.getBeanProvider(RevocationWriter.class));
            social=new Social(template.getMapper(FriendMapper.class),auth,transaction);
        } catch(Exception failure) { pg.close(); throw failure; }
    }
    static PGSimpleDataSource dataSource(String user,String password) {
        var db=new PGSimpleDataSource(); db.setServerNames(new String[]{"127.0.0.1"}); db.setPortNumbers(new int[]{pg.getPort()});
        db.setDatabaseName("social_test"); db.setUser(user); db.setPassword(password); db.setSocketTimeout(15);
        db.setApplicationName("pwim-social-core-test"); return db;
    }
    static void python(String user,String password,String... arguments)throws Exception {
        String program=System.getenv().getOrDefault("PWIM_SOCIAL_PYTHON","python");
        var command=new ArrayList<String>(); command.add(program); command.addAll(List.of(arguments));
        var builder=new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
        var env=builder.environment(); env.keySet().removeIf(k->k.startsWith("PG")||k.startsWith("PWIM_"));
        env.put("PGHOST","127.0.0.1"); env.put("PGPORT",Integer.toString(pg.getPort())); env.put("PGDATABASE","social_test");
        env.put("PGUSER",user); env.put("PGPASSWORD",password);
        String psql=System.getenv("PWIM_SOCIAL_PSQL"); if(psql!=null&&!psql.isBlank()) env.put("PSQL",psql);
        env.put("PWIM_CORE_PASSWORD",corePassword); env.put("PWIM_MIGRATOR_PASSWORD",migratorPassword); env.put("PWIM_GATEWAY_PASSWORD",gatewayPassword);
        var process=builder.start();
        if(!process.waitFor(180,TimeUnit.SECONDS)) { process.destroyForcibly();throw new IllegalStateException("Formal database setup timed out"); }
        String output=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
        if(process.exitValue()!=0) throw new IllegalStateException("Formal database setup failed: "+output);
    }
    @AfterAll static void stop()throws Exception { if(pg!=null) pg.close(); }
    @BeforeEach void clean()throws Exception {
        admin.execute("TRUNCATE group_operation_receipts,user_sync_events,outbox_events,messages,conversation_members,friendships,conversations,sessions,users");
        aliceToken=seed(ALICE,"alice");bobToken=seed(BOB,"bob");charlieToken=seed(CHARLIE,"charlie");
    }
    static String seed(UUID user,String username)throws Exception {
        admin.update("INSERT INTO users(user_id,username,display_name,password_hash) VALUES(?,?,?,'not-a-real-password-hash')",user,username,username.toUpperCase(Locale.ROOT));
        UUID sid=UUID.randomUUID(); long now=Instant.now().getEpochSecond();
        admin.update("INSERT INTO sessions(user_id,client_type,session_id,session_epoch,refresh_token_hash,status,device_id,expires_at) VALUES(?,'DESKTOP',?,1,?,'ACTIVE','test-device',now()+interval '1 hour')",user,sid,Tokens.random());
        return new Tokens(config.signingKey()).sign(new Tokens.Claims(user.toString(),sid.toString(),"DESKTOP",1,now,now+900));
    }
    static int count(String table) { return admin.queryForObject("SELECT count(*) FROM "+table,Integer.class); }
    static void noSocialWrites() { for(String table:List.of("friendships","conversations","conversation_members","user_sync_events","outbox_events")) assertThat(count(table)).as(table).isZero(); }
    static void code(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation,String expected) { assertThatThrownBy(operation).isInstanceOf(ApiFailure.class).hasMessage(expected); }

    @Test void restrictedLoginHasFormalPermissionsAndNoOwnership() {
        assertThat(core.queryForObject("SELECT current_user",String.class)).isEqualTo("pwim_social_core");
        assertThat(admin.queryForObject("SELECT count(*) FROM pwim_migration.history",Integer.class)).isEqualTo(2);
        assertThat(core.queryForObject("SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolbypassrls FROM pg_roles WHERE rolname=current_user",Boolean.class)).isFalse();
        assertThatThrownBy(()->core.execute("CREATE TABLE forbidden_social(id int)")).isInstanceOf(DataAccessException.class);
        assertThat(core.queryForObject("SELECT tableowner FROM pg_tables WHERE tablename='friendships'",String.class)).isEqualTo("pwim_social_migrator");
    }
    @Test void emptyAndBilateralListsContainOnlyPublicPeerFields()throws Exception {
        assertThat(social.list(aliceToken)).isEmpty();assertThat(social.list(bobToken)).isEmpty();assertThat(social.list(charlieToken)).isEmpty();
        var result=social.add(aliceToken,BOB);
        var a=social.list(aliceToken);var b=social.list(bobToken);
        assertThat(a).hasSize(1);assertThat(b).hasSize(1);assertThat(a.getFirst().userId()).isEqualTo(BOB);assertThat(b.getFirst().userId()).isEqualTo(ALICE);
        assertThat(a.getFirst().directConversationId()).isEqualTo(result.directConversationId());assertThat(b.getFirst().directConversationId()).isEqualTo(result.directConversationId());
        assertThat(new ObjectMapper().writeValueAsString(a)).doesNotContain("password","token","session","created_at");
        assertThat(social.list(charlieToken)).isEmpty();
    }
    @Test void listOrderIsUsernameThenUuid() {
        social.add(aliceToken,CHARLIE);social.add(aliceToken,BOB);
        assertThat(social.list(aliceToken)).extracting(FriendMapper.FriendView::username).containsExactly("bob","charlie");
    }
    @Test void reverseActorUsesPostgresUnsignedUuidOrder() {
        assertThat(ALICE.compareTo(BOB)).isPositive();
        var result=social.add(bobToken,ALICE);
        assertThat(result.lowUserId()).isEqualTo(ALICE);assertThat(result.highUserId()).isEqualTo(BOB);
        assertThat(admin.queryForObject("SELECT user_id FROM conversation_members WHERE role='OWNER'",UUID.class)).isEqualTo(BOB);
        assertThat(admin.queryForList("SELECT user_id FROM conversation_members ORDER BY user_id",UUID.class)).containsExactly(ALICE,BOB);
    }
    @Test void concurrentBilateralAddsAndReplayHaveOneCanonicalResult()throws Exception {
        var start=new CountDownLatch(1);
        List<Social.AddResult> results=new ArrayList<>();
        try(var pool=Executors.newFixedThreadPool(8)) {
            List<Future<Social.AddResult>> futures=new ArrayList<>();
            for(int i=0;i<8;i++){boolean reverse=i%2==1;futures.add(pool.submit(()->{start.await();return social.add(reverse?bobToken:aliceToken,reverse?ALICE:BOB);}));}
            start.countDown();for(var future:futures)results.add(future.get(30,TimeUnit.SECONDS));
        }
        assertThat(results.stream().filter(Social.AddResult::created).count()).isEqualTo(1);
        assertThat(results).extracting(Social.AddResult::directConversationId).containsOnly(results.getFirst().directConversationId());
        assertThat(count("friendships")).isEqualTo(1);assertThat(count("conversations")).isEqualTo(1);assertThat(count("conversation_members")).isEqualTo(2);
        var before=admin.queryForList("SELECT cursor_id,event_type,payload::text FROM user_sync_events ORDER BY cursor_id");
        assertThat(social.add(aliceToken,BOB).created()).isFalse();assertThat(social.add(bobToken,ALICE).created()).isFalse();
        assertThat(admin.queryForList("SELECT cursor_id,event_type,payload::text FROM user_sync_events ORDER BY cursor_id")).isEqualTo(before);
        assertThat(admin.queryForObject("SELECT revision FROM friendships",Long.class)).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT revision FROM conversations",Long.class)).isEqualTo(1);
    }
    @Test void completeEventsUsePersistentRevisionsAndNoOutboxOrCursorPayload()throws Exception {
        UUID conversation=existingDirect(true);
        admin.update("UPDATE conversations SET revision=7 WHERE conversation_id=?",conversation);
        var result=social.add(bobToken,ALICE);assertThat(result.created()).isTrue();
        assertThat(count("conversations")).isEqualTo(1);assertThat(count("conversation_members")).isEqualTo(2);assertThat(count("user_sync_events")).isEqualTo(4);assertThat(count("outbox_events")).isZero();
        var json=new ObjectMapper();var events=admin.queryForList("SELECT user_id,event_type,payload::text AS payload FROM user_sync_events ORDER BY user_id,cursor_id");
        Set<UUID> eventIds=new HashSet<>();Map<UUID,List<String>> kinds=new HashMap<>();
        for(var event:events) {
            var payload=json.readTree((String)event.get("payload"));UUID recipient=(UUID)event.get("user_id");
            kinds.computeIfAbsent(recipient,k->new ArrayList<>()).add((String)event.get("event_type"));
            eventIds.add(UUID.fromString(payload.path("eventId").asText()));assertThat(payload.size()).isEqualTo(4);
            assertThat(payload.path("subjectId").asText()).isEqualTo(conversation.toString());assertThat(payload.path("kind").asText()).isEqualTo(event.get("event_type"));
            assertThat(payload.path("revision").asLong()).isEqualTo("friend.changed".equals(event.get("event_type"))?1:7);
            assertThat(payload.has("cursor")).isFalse();
        }
        assertThat(eventIds).hasSize(4);assertThat(kinds.keySet()).containsExactlyInAnyOrder(ALICE,BOB);
        for(var list:kinds.values())assertThat(list).containsExactly("friend.changed","conversation.changed");
    }
    static UUID existingDirect(boolean members) {
        UUID id=UUID.randomUUID();admin.update("INSERT INTO conversations(conversation_id,kind,direct_user_low_id,direct_user_high_id,created_by) VALUES(?,'DIRECT',?,?,?)",id,ALICE,BOB,ALICE);
        if(members){admin.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'OWNER'),(?,?,'MEMBER')",id,ALICE,id,BOB);}
        return id;
    }
    @ParameterizedTest @ValueSource(strings={"missing","left","extra","role"})
    void inconsistentExistingDirectIsRejectedWithoutRepair(String damage) {
        UUID id=existingDirect(!damage.equals("missing"));
        if(damage.equals("left"))admin.update("UPDATE conversation_members SET left_at=now() WHERE user_id=?",BOB);
        if(damage.equals("extra"))admin.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'MEMBER')",id,CHARLIE);
        if(damage.equals("role"))admin.update("UPDATE conversation_members SET role='OWNER' WHERE user_id=?",BOB);
        var before=admin.queryForList("SELECT * FROM conversation_members ORDER BY user_id");
        code(()->social.add(aliceToken,BOB),"FRIENDSHIP_STATE_CONFLICT");
        assertThat(count("friendships")).isZero();assertThat(count("user_sync_events")).isZero();
        assertThat(admin.queryForList("SELECT * FROM conversation_members ORDER BY user_id")).isEqualTo(before);
    }
    @Test void replayChecksExistingMembersAndDoesNotRepair() {
        social.add(aliceToken,BOB);admin.update("UPDATE conversation_members SET left_at=now() WHERE user_id=?",BOB);
        code(()->social.add(bobToken,ALICE),"FRIENDSHIP_STATE_CONFLICT");
        assertThat(count("user_sync_events")).isEqualTo(4);assertThat(admin.queryForObject("SELECT left_at IS NOT NULL FROM conversation_members WHERE user_id=?",Boolean.class,BOB)).isTrue();
    }
    @Test void invalidTargetsAndIdentityAreExplicitAndDoNotWrite() {
        code(()->social.add(aliceToken,null),"VALIDATION_FAILED");code(()->social.add(aliceToken,ALICE),"FRIEND_SELF_NOT_ALLOWED");
        code(()->social.add(aliceToken,UUID.randomUUID()),"USER_NOT_FOUND");
        code(()->social.add("invalid",BOB),"AUTH_TOKEN_INVALID");code(()->social.list("invalid"),"AUTH_TOKEN_INVALID");noSocialWrites();
    }
    @ParameterizedTest @ValueSource(strings={"revoked","expired","epoch"})
    void invalidStoredSessionRejectsAddAndList(String mode) {
        switch(mode){case "revoked"->admin.update("UPDATE sessions SET status='REVOKED' WHERE user_id=?",ALICE);
            case "expired"->admin.update("UPDATE sessions SET expires_at=now()-interval '1 second' WHERE user_id=?",ALICE);
            case "epoch"->admin.update("UPDATE sessions SET session_epoch=2 WHERE user_id=?",ALICE);default->throw new AssertionError();}
        String expected=mode.equals("epoch")?"AUTH_SESSION_EPOCH_STALE":"AUTH_SESSION_REVOKED";
        code(()->social.add(aliceToken,BOB),expected);code(()->social.list(aliceToken),expected);noSocialWrites();
    }
    @ParameterizedTest @ValueSource(strings={"friendship","second-member","first-recipient","second-recipient","second-event"})
    void everyIntermediateInsertFailureRollsBackAllSocialWrites(String stage) {
        String table=stage.equals("friendship")?"friendships":stage.equals("second-member")?"conversation_members":"user_sync_events";
        String condition=switch(stage){case "friendship"->"false";case "second-member","second-recipient"->"user_id<>'"+BOB+"'::uuid";
            case "first-recipient"->"user_id<>'"+ALICE+"'::uuid";case "second-event"->"event_type<>'conversation.changed'";default->throw new AssertionError();};
        admin.execute("ALTER TABLE "+table+" ADD CONSTRAINT injected_social_failure CHECK("+condition+")");
        try {assertThatThrownBy(()->social.add(aliceToken,BOB)).isInstanceOf(DataAccessException.class);noSocialWrites();}
        finally {admin.execute("ALTER TABLE "+table+" DROP CONSTRAINT injected_social_failure");}
        assertThat(social.add(aliceToken,BOB).created()).isTrue();assertThat(count("user_sync_events")).isEqualTo(4);
    }
    @Test void caughtNestedFailureStillMarksOuterTransactionRollbackOnly() {
        admin.execute("ALTER TABLE friendships ADD CONSTRAINT injected_social_failure CHECK(false)");
        try {
            assertThatThrownBy(()->transaction.executeWithoutResult(status->{
                try {social.add(aliceToken,BOB);}catch(DataAccessException expected){ /* Caller cannot turn failure into a commit. */ }
            })).isInstanceOf(UnexpectedRollbackException.class);noSocialWrites();
        } finally {admin.execute("ALTER TABLE friendships DROP CONSTRAINT injected_social_failure");}
    }
    @Test void queryFailureIsNotAnEmptyListOrFakeConflict() {
        admin.execute("ALTER TABLE friendships RENAME TO unavailable_friendships");
        try {assertThatThrownBy(()->social.list(aliceToken)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(()->social.add(aliceToken,BOB)).isInstanceOf(DataAccessException.class);}
        finally {admin.execute("ALTER TABLE unavailable_friendships RENAME TO friendships");}
        noSocialWrites();
    }
    static void awaitBlocked(int required)throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(System.nanoTime()<deadline) {
            int blocked=admin.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE usename='pwim_social_core' AND wait_event_type='Lock'",Integer.class);
            if(blocked>=required)return;
            Thread.sleep(20);
        }
        throw new AssertionError("Social did not reach the real PostgreSQL user lock");
    }
    @Test void distinctPairsShareRecipientLockBeforeAllocatingAnyEvents()throws Exception {
        try(var pool=Executors.newFixedThreadPool(2)) {
            try(var lock=dataSource("postgres","").getConnection()) {
                lock.setAutoCommit(false);
                try(var stmt=lock.prepareStatement("SELECT user_id FROM users WHERE user_id=? FOR UPDATE")){stmt.setObject(1,ALICE);stmt.executeQuery().close();}
                var b=pool.submit(()->social.add(aliceToken,BOB));var c=pool.submit(()->social.add(aliceToken,CHARLIE));
                try {awaitBlocked(2);assertThat(b.isDone()).isFalse();assertThat(c.isDone()).isFalse();noSocialWrites();}
                finally {lock.commit();}
                b.get(30,TimeUnit.SECONDS);c.get(30,TimeUnit.SECONDS);
            }
        }
        assertThat(count("friendships")).isEqualTo(2);assertThat(count("user_sync_events")).isEqualTo(8);
        assertThat(admin.queryForList("SELECT event_type FROM user_sync_events WHERE user_id=? ORDER BY cursor_id",String.class,ALICE))
            .containsExactly("friend.changed","conversation.changed","friend.changed","conversation.changed");
    }
    @Test void sessionIsRevalidatedAfterWaitingForUserLock()throws Exception {
        try(var lock=dataSource("postgres","").getConnection();var pool=Executors.newSingleThreadExecutor()) {
            lock.setAutoCommit(false);
            try(var stmt=lock.prepareStatement("SELECT user_id FROM users WHERE user_id=? FOR UPDATE")){stmt.setObject(1,ALICE);stmt.executeQuery().close();}
            var pending=pool.submit(()->social.add(aliceToken,BOB));
            try {awaitBlocked(1);admin.update("UPDATE sessions SET session_epoch=2 WHERE user_id=?",ALICE);noSocialWrites();}
            finally {lock.commit();}
            assertThatThrownBy(()->pending.get(30,TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ApiFailure.class).hasRootCauseMessage("AUTH_SESSION_EPOCH_STALE");
        }
        noSocialWrites();
    }
}
