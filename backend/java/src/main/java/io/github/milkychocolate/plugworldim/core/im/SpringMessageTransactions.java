package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.core.persistence.MessageDeliveryMapper;
import java.util.Objects;
import java.util.function.ToIntFunction;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs publication work in an independent short transaction on the Core DataSource. */
public final class SpringMessageTransactions implements MessagePublisher.Transactions {
    private final TransactionTemplate transaction;
    private final MessageDeliveryMapper mapper;

    public SpringMessageTransactions(SqlSessionTemplate sessions, DataSourceTransactionManager manager) {
        Objects.requireNonNull(sessions); Objects.requireNonNull(manager);
        if(sessions.getSqlSessionFactory().getConfiguration().getEnvironment().getDataSource()!=manager.getDataSource())
            throw new IllegalArgumentException("Publication Mapper and transaction manager must share a DataSource.");
        mapper=sessions.getMapper(MessageDeliveryMapper.class);
        transaction=new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(10);
    }

    @Override public int execute(ToIntFunction<MessageDeliveryMapper> work) {
        Objects.requireNonNull(work);
        return transaction.execute(status -> work.applyAsInt(mapper));
    }
}
