package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.core.MessageHttp;
import io.github.milkychocolate.plugworldim.core.persistence.MessageMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
}
