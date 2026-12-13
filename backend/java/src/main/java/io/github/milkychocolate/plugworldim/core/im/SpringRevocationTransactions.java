package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.core.persistence.RevocationDeliveryMapper;
import java.util.Objects;
import java.util.function.ToIntFunction;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Owns a short publication transaction, separate from the authentication write transaction. */
public final class SpringRevocationTransactions implements RevocationPublisher.Transactions {
    private final TransactionTemplate transaction;
    private final RevocationDeliveryMapper mapper;

    public SpringRevocationTransactions(SqlSessionTemplate sessions, DataSourceTransactionManager manager) {
        Objects.requireNonNull(sessions);
        Objects.requireNonNull(manager);
        if (sessions.getSqlSessionFactory().getConfiguration().getEnvironment().getDataSource() != manager.getDataSource()) {
            throw new IllegalArgumentException("Publication Mapper and transaction manager must share a DataSource.");
        }
        mapper = sessions.getMapper(RevocationDeliveryMapper.class);
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(10);
    }

    @Override public int execute(ToIntFunction<RevocationDeliveryMapper> work) {
        Objects.requireNonNull(work);
        return transaction.execute(status -> work.applyAsInt(mapper));
    }
}
