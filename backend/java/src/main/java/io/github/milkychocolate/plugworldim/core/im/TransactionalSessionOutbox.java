package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.RevocationWriter;
import io.github.milkychocolate.plugworldim.core.persistence.OutboxMapper;
import java.util.Objects;
import java.util.UUID;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Joins the caller's transaction; failures mark it rollback-only even if the caller catches them. */
public final class TransactionalSessionOutbox implements SessionOutbox, RevocationWriter {
    private final OutboxMapper mapper;
    private final TransactionTemplate mandatory;

    public TransactionalSessionOutbox(SqlSessionTemplate sessions, DataSourceTransactionManager manager) {
        Objects.requireNonNull(sessions, "sessions");
        Objects.requireNonNull(manager, "manager");
        if (sessions.getSqlSessionFactory().getConfiguration().getEnvironment().getDataSource() != manager.getDataSource())
            throw new IllegalArgumentException("Outbox Mapper and transaction manager must share a DataSource.");
        mapper = sessions.getMapper(OutboxMapper.class);
        mandatory = new TransactionTemplate(manager);
        mandatory.setPropagationBehavior(TransactionDefinition.PROPAGATION_MANDATORY);
    }

    @Override public void enqueue(UUID eventId, UUID userId, UUID sessionId, String reason) {
        enqueueRevocation(new Revocation(eventId, userId, sessionId, Reason.valueOf(reason)));
    }

    @Override public void enqueueRevocation(Revocation event) {
        Objects.requireNonNull(event, "event");
        mandatory.executeWithoutResult(status -> {
            if (mapper.insertRevocation(event) != 1) throw new IllegalStateException("Outbox insert did not affect one row.");
            if (mapper.insertUserRevocation(event) != 1) throw new IllegalStateException("User event insert did not affect one row.");
        });
    }
}
