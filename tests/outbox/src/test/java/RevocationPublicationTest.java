import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.core.im.RevocationPublisher;
import io.github.milkychocolate.plugworldim.core.im.RevocationPollingLifecycle;
import io.github.milkychocolate.plugworldim.core.im.SpringRevocationTransactions;
import io.github.milkychocolate.plugworldim.core.persistence.RevocationDeliveryMapper;
import io.nats.client.Connection;
import io.nats.client.Nats;
import io.nats.client.Subscription;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Files;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

/** Uses only a temporary PostgreSQL cluster and a new loopback NATS server. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
final class RevocationPublicationTest {
    private Process server;
    private java.nio.file.Path log;
    private EmbeddedPostgres postgres;
    private String url;
    private static final Duration WAIT = Duration.ofSeconds(3);
    private static final ObjectMapper JSON = new ObjectMapper();
    private JdbcTemplate db;
    private RevocationPublisher.Transactions transactions;
    private Connection connection;
    private Subscription received;
    private RevocationPublisher publisher;

    private class NatsTransport implements RevocationPublisher.Transport {
        public void publish(String subject, byte[] data) { connection.publish(subject, data); }
        public void flush(Duration timeout) throws InterruptedException, TimeoutException {
            connection.flush(timeout);
        }
    }

    @BeforeAll void start() throws Exception {
        var binary = System.getProperty("nats.server");
        if (binary == null || binary.isBlank()) throw new IllegalArgumentException("Set -Dnats.server to the NATS executable");
        log = Files.createTempFile("pwim-it-nats-", ".log");
        server = new ProcessBuilder(binary, "-a", "127.0.0.1", "-p", "-1")
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        var address = Pattern.compile("Listening for client connections on (127[.]0[.]0[.]1:[0-9]+)");
        var deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (server.isAlive() && System.nanoTime() < deadline) {
            var output = Files.readString(log);
            var match = address.matcher(output);
            if (match.find() && output.contains("Server is ready")) {
                url = "nats://" + match.group(1);
                break;
            }
            Thread.sleep(50);
        }
        if (url == null) throw new IllegalStateException("Test NATS startup failed: " + Files.readString(log));
        postgres = EmbeddedPostgres.builder().setPort(0).start();
        var source = postgres.getPostgresDatabase();
        db = new JdbcTemplate(source);
        db.execute("""
            CREATE TABLE outbox_events (
                event_id uuid PRIMARY KEY, aggregate_type text NOT NULL, aggregate_id uuid NOT NULL,
                event_type text NOT NULL, payload jsonb NOT NULL, created_at timestamptz NOT NULL,
                attempts integer NOT NULL DEFAULT 0, published_at timestamptz)
            """);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mappers/core/RevocationDeliveryMapper.xml"));
        var sessions = new SqlSessionTemplate(factory.getObject());
        transactions = new SpringRevocationTransactions(sessions, new DataSourceTransactionManager(source));
    }

    @AfterAll void stop() throws Exception {
        try {
            if (postgres != null) postgres.close();
        } finally {
            if (server != null) server.destroyForcibly().waitFor();
            if (log != null) Files.deleteIfExists(log);
        }
    }

    @BeforeEach void connect() throws Exception {
        db.execute("TRUNCATE outbox_events");
        connection = Nats.connect(url);
        received = connection.subscribe("session.revoked");
        connection.flush(WAIT);
        publisher = new RevocationPublisher(transactions, new NatsTransport());
    }

    @AfterEach void disconnect() throws Exception {
        if (connection != null) connection.close();
    }

    private UUID enqueue(int order) {
        UUID session = UUID.randomUUID();
        db.update("""
            INSERT INTO outbox_events(event_id, aggregate_type, aggregate_id, event_type, payload, created_at)
            VALUES (?, 'session', ?, 'session.revoked',
                    jsonb_build_object('sessionId', ?::text, 'reason', 'LOGOUT'), to_timestamp(?))
            """, UUID.randomUUID(), session, session, order);
        return session;
    }

    private UUID receive() throws Exception {
        var message = received.nextMessage(WAIT);
        assertThat(message).isNotNull();
        var data = JSON.readTree(message.getData());
        var session = UUID.fromString(data.get("sessionId").asText());
        assertThat(data).isEqualTo(JSON.valueToTree(Map.of("sessionId", session.toString(), "reason", "LOGOUT")));
        return session;
    }

    private void assertPublished(int count) {
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NOT NULL",
                Integer.class)).isEqualTo(count);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE attempts <> " +
                "CASE WHEN published_at IS NULL THEN 0 ELSE 1 END", Integer.class)).isZero();
    }

    @Test void periodicPublicationRetriesFailedFlush() throws Exception {
        var session = enqueue(1);
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var retrying = new RevocationPublisher(transactions, new NatsTransport() {
            @Override public void flush(Duration timeout) throws InterruptedException, TimeoutException {
                super.flush(timeout);
                if (attempts.incrementAndGet() == 1) throw new TimeoutException("injected acknowledgement loss");
            }
        });
        var worker = new RevocationPollingLifecycle(retrying, Duration.ofMillis(20), WAIT);
        try {
            worker.start();
            assertThat(receive()).isEqualTo(session);
            assertThat(receive()).isEqualTo(session);
            awaitPublished(1);
        } finally { worker.stop(); }
        assertPublished(1);
        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test void newLifecycleAndConnectionRecoverPendingRowsAfterStop() throws Exception {
        var first = enqueue(1);
        var worker = new RevocationPollingLifecycle(publisher, Duration.ofMillis(20), WAIT);
        try { worker.start(); assertThat(receive()).isEqualTo(first); awaitPublished(1); }
        finally { worker.stop(); }
        var pending = enqueue(2);
        assertThat(received.nextMessage(Duration.ofMillis(100))).isNull();
        assertPublished(1);
        connection.close();
        connection = Nats.connect(url);
        received = connection.subscribe("session.revoked");
        connection.flush(WAIT);
        var recovered = new RevocationPollingLifecycle(new RevocationPublisher(transactions, new NatsTransport()),
                Duration.ofMillis(20), WAIT);
        try { recovered.start(); assertThat(receive()).isEqualTo(pending); awaitPublished(2); }
        finally { recovered.stop(); }
        assertPublished(2);
    }

    private void awaitPublished(int count) throws Exception {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            if (db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NOT NULL", Integer.class) == count) return;
            Thread.sleep(10);
        }
        assertPublished(count);
    }

    @Test void killedJvmLeavesPendingRowAndNewJvmRepublishesIt() throws Exception {
        var session = enqueue(1);
        var first = child("pause-before-marker");
        try {
            assertThat(receive()).isEqualTo(session);
            assertPublished(0);
        } finally {
            first.destroyForcibly();
            assertThat(first.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        }
        var replacement = child("normal");
        try {
            assertThat(receive()).isEqualTo(session);
            awaitPublished(1);
            replacement.getOutputStream().write('\n');
            replacement.getOutputStream().flush();
            assertThat(replacement.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(replacement.exitValue()).isZero();
        } finally {
            replacement.destroyForcibly();
            replacement.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertPublished(1);
    }

    private Process child(String mode) throws Exception {
        String jdbc;
        try (var dbConnection = postgres.getPostgresDatabase().getConnection()) {
            jdbc = dbConnection.getMetaData().getURL();
        }
        return new ProcessBuilder(java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                "OutboxWorkerProcess", jdbc, url, mode)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
    }

    @Test void concurrentBatches() throws Exception {
        var expected = new HashSet<UUID>();
        for (int i = 0; i < 33; i++) expected.add(enqueue(i));
        db.update("UPDATE outbox_events SET event_type='message.created' WHERE aggregate_id=?", enqueue(-1));
        // Keep the first transaction's 32 locks held while another connection runs a complete cycle.
        var first = new RevocationPublisher(transactions, new NatsTransport() {
            @Override public void flush(Duration timeout) throws InterruptedException, TimeoutException {
                assertThat(publisher.publishBatch()).isEqualTo(1);
                super.flush(timeout);
            }
        });
        assertThat(first.publishBatch()).isEqualTo(32);
        assertPublished(33);
        for (int i = 0; i < 33; i++) assertThat(expected.remove(receive())).isTrue();
        assertThat(expected).isEmpty();
        assertThat(publisher.publishBatch()).isZero();
        assertThat(received.nextMessage(Duration.ofMillis(100))).isNull();
    }

    @Test void flushFailureAndRetry() throws Exception {
        var session = enqueue(1);
        // Inject a lost acknowledgement after a real round trip. Delivery is at least once.
        var failing = new RevocationPublisher(transactions, new NatsTransport() {
            @Override public void flush(Duration timeout) throws InterruptedException, TimeoutException {
                super.flush(timeout);
                throw new TimeoutException("injected lost flush confirmation");
            }
        });
        assertThatThrownBy(failing::publishBatch).hasCauseInstanceOf(TimeoutException.class);
        assertPublished(0);
        assertThat(receive()).isEqualTo(session);
        assertThat(publisher.publishBatch()).isEqualTo(1);
        assertThat(receive()).isEqualTo(session);
        assertPublished(1);
    }

    @Test void failedMarkerRollsBackBatch() throws Exception {
        var first = enqueue(1);
        var second = enqueue(2);
        db.execute("""
            CREATE OR REPLACE FUNCTION skip_second() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF NEW.created_at = to_timestamp(2) THEN RETURN NULL; END IF;
              RETURN NEW;
            END $$
            """);
        db.execute("CREATE TRIGGER skip_second BEFORE UPDATE ON outbox_events " +
                   "FOR EACH ROW EXECUTE FUNCTION skip_second()");
        try {
            assertThatThrownBy(publisher::publishBatch).hasMessageContaining("Expected one pending");
            assertPublished(0);
        } finally {
            db.execute("DROP TRIGGER skip_second ON outbox_events");
        }
        assertThat(publisher.publishBatch()).isEqualTo(2);
        assertPublished(2);
        for (int pass = 0; pass < 2; pass++) {
            assertThat(receive()).isEqualTo(first);
            assertThat(receive()).isEqualTo(second);
        }
    }

    @Test void invalidBatchIsNotSent() throws Exception {
        enqueue(1);
        db.update("UPDATE outbox_events SET payload = payload || jsonb_build_object('extra', true) " +
                "WHERE aggregate_id = ?", enqueue(2));
        assertThatThrownBy(publisher::publishBatch).hasMessageContaining("Invalid revocation payload");
        assertPublished(0);
        connection.flush(WAIT);
        assertThat(received.nextMessage(Duration.ofMillis(100))).isNull();
    }

    @Test void interruptedFlush() throws Exception {
        enqueue(1);
        var interrupted = new RevocationPublisher(transactions, new NatsTransport() {
            @Override public void flush(Duration timeout) throws InterruptedException {
                throw new InterruptedException("injected shutdown");
            }
        });
        assertThatThrownBy(interrupted::publishBatch).hasCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.interrupted()).isTrue();
        assertPublished(0);
    }

    @Test void closedConnectionLeavesPendingForNextWorker() throws Exception {
        var session = enqueue(1);
        connection.close();
        assertThatThrownBy(publisher::publishBatch).isInstanceOf(IllegalStateException.class);
        assertPublished(0);
        connection = Nats.connect(url);
        received = connection.subscribe("session.revoked");
        connection.flush(WAIT);
        assertThat(publisher.publishBatch()).isEqualTo(1);
        assertThat(receive()).isEqualTo(session);
        assertPublished(1);
    }
}
