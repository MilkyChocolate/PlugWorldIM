package io.github.milkychocolate.plugworldim.core.im;

import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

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
}
