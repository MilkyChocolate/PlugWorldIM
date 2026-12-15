package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.MessageHttp;
import io.github.milkychocolate.plugworldim.core.persistence.MessageMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import io.nats.client.Connection;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.context.LifecycleProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicitly import into Core only; the Gateway must never load this writer. */
@Configuration(proxyBeanMethods = false)
public class OutboxConfiguration {
    @Bean
    SpringRevocationTransactions revocationTransactions(SqlSessionTemplate sessions, DataSourceTransactionManager manager) {
        return new SpringRevocationTransactions(sessions, manager);
    }

    @Bean
    TransactionalSessionOutbox sessionOutbox(SqlSessionTemplate sessions, DataSourceTransactionManager manager) {
        return new TransactionalSessionOutbox(sessions, manager);
    }

    @Bean
    MessageService messageService(MessageMapper messages, UserMapper users, AuthService auth,
                                  TransactionTemplate transaction) {
        return new MessageService(messages, users, auth, transaction);
    }

    @Bean
    MessageHttp.Sender messageSender(MessageService service) {
        return (token, request) -> {
            var saved = service.send(token, request);
            return new MessageHttp.Receipt(saved.requestId(), saved.conversationId(), saved.messageId(),
                    saved.seq(), saved.createdAt());
        };
    }

    @Bean
    SpringMessageTransactions messageTransactions(SqlSessionTemplate sessions, DataSourceTransactionManager manager) {
        return new SpringMessageTransactions(sessions, manager);
    }

    @Profile("!db-only")
    @Bean
    MessagePublisher messagePublisher(SpringMessageTransactions transactions, Connection nats) {
        return new MessagePublisher(work -> transactions.execute(mapper -> {
            long reconnects=nats.getStatistics().getReconnects();
            int count=work.applyAsInt(mapper);
            if(count>0 && reconnects!=nats.getStatistics().getReconnects())
                throw new IllegalStateException("NATS reconnected during message publication");
            return count;
        }),new MessagePublisher.Transport() {
            @Override public void publish(String subject, byte[] data) {
                if(nats.getStatus()!=Connection.Status.CONNECTED)
                    throw new IllegalStateException("NATS unavailable for message publication");
                nats.publish(subject,data);
            }
            @Override public void flush(Duration timeout) throws TimeoutException,InterruptedException {
                nats.flush(timeout);
            }
        });
    }

    @Profile("!db-only")
    @Bean
    MessagePollingLifecycle messagePollingLifecycle(MessagePublisher publisher, Config config,
                                                   LifecycleProperties lifecycle) {
        var stopTimeout=Duration.ofMillis(config.revocationStopTimeoutMillis);
        if(stopTimeout.compareTo(lifecycle.getTimeoutPerShutdownPhase())>=0)
            throw new IllegalArgumentException("Revocation stop timeout must be shorter than the Spring shutdown phase");
        return new MessagePollingLifecycle(publisher,Duration.ofMillis(config.revocationPollMillis),stopTimeout);
    }
}
