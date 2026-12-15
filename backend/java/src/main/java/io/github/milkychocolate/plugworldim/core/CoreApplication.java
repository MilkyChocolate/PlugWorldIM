package io.github.milkychocolate.plugworldim.core;

import io.github.milkychocolate.plugworldim.ServiceRole;
import io.github.milkychocolate.plugworldim.auth.*;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.config.NatsConfiguration;
import io.github.milkychocolate.plugworldim.core.im.RevocationPublisher;
import io.github.milkychocolate.plugworldim.core.im.RevocationPollingLifecycle;
import io.github.milkychocolate.plugworldim.core.im.SyncCursor;
import io.github.milkychocolate.plugworldim.core.im.SyncConfiguration;
import io.github.milkychocolate.plugworldim.core.im.SyncHttp;
import org.springframework.boot.autoconfigure.context.LifecycleProperties;
import io.nats.client.Connection;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import io.github.milkychocolate.plugworldim.core.persistence.SessionMapper;
import org.springframework.beans.factory.ObjectProvider;
import io.github.milkychocolate.plugworldim.config.PersistenceConfiguration;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import io.github.milkychocolate.plugworldim.health.HealthController;
import io.github.milkychocolate.plugworldim.core.im.Social;
import io.github.milkychocolate.plugworldim.core.im.SocialHttp;
import io.github.milkychocolate.plugworldim.core.im.Groups;
import io.github.milkychocolate.plugworldim.core.im.GroupsHttp;
import io.github.milkychocolate.plugworldim.core.persistence.FriendMapper;
import io.github.milkychocolate.plugworldim.core.persistence.GroupMapper;
import javax.sql.DataSource;
import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, MybatisAutoConfiguration.class})
@Import({PersistenceConfiguration.class, NatsConfiguration.class, HealthController.class, CoreAuth.class,
        io.github.milkychocolate.plugworldim.core.im.OutboxConfiguration.class, SocialHttp.class, GroupsHttp.class,
        SyncHttp.class, SyncConfiguration.class, MessageHttp.class})
@MapperScan(basePackageClasses = UserMapper.class)
public class CoreApplication {
    @Bean SyncCursor syncCursor(Config config) {
        return new SyncCursor(config.cursorSigningKey());
    }

    @Profile("!db-only")
    @Bean RevocationPollingLifecycle revocationPollingLifecycle(
            RevocationPublisher publisher, Config config, LifecycleProperties lifecycle) {
        var stopTimeout = Duration.ofMillis(config.revocationStopTimeoutMillis);
        if (stopTimeout.compareTo(lifecycle.getTimeoutPerShutdownPhase()) >= 0) {
            throw new IllegalArgumentException("Revocation stop timeout must be shorter than the Spring shutdown phase");
        }
        return new RevocationPollingLifecycle(publisher, Duration.ofMillis(config.revocationPollMillis), stopTimeout);
    }

    @Profile("!db-only")
    @Bean RevocationPublisher revocationPublisher(RevocationPublisher.Transactions transactions, Connection nats) {
        // A PONG from a new connection cannot confirm sends on the previous connection.
        return new RevocationPublisher(work -> transactions.execute(mapper -> {
            long reconnects = nats.getStatistics().getReconnects();
            int count = work.applyAsInt(mapper);
            if (count > 0 && reconnects != nats.getStatistics().getReconnects()) {
                throw new IllegalStateException("NATS reconnected during revocation publication");
            }
            return count;
        }), new RevocationPublisher.Transport() {
            @Override public void publish(String subject, byte[] data) {
                if (nats.getStatus() != Connection.Status.CONNECTED) {
                    throw new IllegalStateException("NATS unavailable for revocation publication");
                }
                nats.publish(subject, data);
            }
            @Override public void flush(Duration timeout) throws TimeoutException, InterruptedException {
                nats.flush(timeout);
            }
        });
    }

    @Bean Social social(FriendMapper friends, AuthService auth, TransactionTemplate transaction) {
        return new Social(friends, auth, transaction);
    }
    @Bean Groups groups(GroupMapper groups, AuthService auth, TransactionTemplate transaction) {
        return new Groups(groups, auth, transaction);
    }
    @Bean AuthService authService(UserMapper users, SessionMapper sessions, TransactionTemplate transaction,
                                 Config config, ObjectProvider<RevocationWriter> revocations) {
        return new AuthService(users,sessions,transaction,config,revocations);
    }
    @Bean ServiceRole serviceRole() { return ServiceRole.CORE; }
    @Bean DataSourceTransactionManager transactionManager(DataSource db) {
        return new DataSourceTransactionManager(db);
    }
    @Bean TransactionTemplate transactionTemplate(DataSourceTransactionManager manager) {
        return new TransactionTemplate(manager);
    }
}
