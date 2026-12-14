import io.github.milkychocolate.plugworldim.core.im.RevocationPollingLifecycle;
import io.github.milkychocolate.plugworldim.core.im.RevocationPublisher;
import io.github.milkychocolate.plugworldim.core.im.SpringRevocationTransactions;
import io.nats.client.Nats;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/** Child JVM for crash/restart evidence against disposable, loopback-only test services. */
public final class OutboxWorkerProcess {
    public static void main(String[] args) throws Exception {
        var source = new PGSimpleDataSource();
        source.setURL(args[0]); source.setUser("postgres");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mappers/core/RevocationDeliveryMapper.xml"));
        var tx = new SpringRevocationTransactions(new SqlSessionTemplate(factory.getObject()),
                new DataSourceTransactionManager(source));
        try (var connection = Nats.connect(args[1])) {
            var transport = new RevocationPublisher.Transport() {
                public void publish(String subject, byte[] payload) { connection.publish(subject, payload); }
                public void flush(Duration timeout) throws InterruptedException, TimeoutException {
                    connection.flush(timeout);
                    if ("pause-before-marker".equals(args[2])) new CountDownLatch(1).await();
                }
            };
            var worker = new RevocationPollingLifecycle(new RevocationPublisher(tx, transport),
                    Duration.ofMillis(20), Duration.ofSeconds(3));
            try {
                worker.start();
                new BufferedReader(new InputStreamReader(System.in)).readLine();
            } finally { worker.stop(); }
        }
    }
}
