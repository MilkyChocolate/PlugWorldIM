package io.github.milkychocolate.plugworldim.gateway;

import io.github.milkychocolate.plugworldim.ServiceRole;
import io.github.milkychocolate.plugworldim.config.PersistenceConfiguration;
import io.github.milkychocolate.plugworldim.config.NatsConfiguration;
import io.nats.client.Connection;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import io.github.milkychocolate.plugworldim.gateway.persistence.GatewaySessionMapper;
import io.github.milkychocolate.plugworldim.health.HealthController;
import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@EnableScheduling
@EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, MybatisAutoConfiguration.class,
        DataSourceTransactionManagerAutoConfiguration.class, TransactionAutoConfiguration.class})
@Import({PersistenceConfiguration.class, NatsConfiguration.class, HealthController.class, Gateway.class})
@MapperScan(basePackageClasses = GatewaySessionMapper.class)
public class GatewayApplication {
    @Profile("!db-only")
    @Bean(destroyMethod = "close")
    AutoCloseable messageSubscription(Connection nats, Gateway gateway) throws InterruptedException, TimeoutException {
        // Separate dispatcher so a slow delivery decision cannot queue behind or delay revocations.
        var dispatcher = nats.createDispatcher(message -> gateway.onMessage(message.getData()));
        dispatcher.subscribe("message.created");
        nats.flush(Duration.ofSeconds(2));
        return () -> nats.closeDispatcher(dispatcher);
    }

    @Profile("!db-only")
    @Bean(destroyMethod = "close")
    AutoCloseable revocationSubscription(Connection nats, Gateway gateway) throws InterruptedException, TimeoutException {
        // Broadcast to every Gateway instance, each of which owns different sockets.
        var dispatcher = nats.createDispatcher(message -> gateway.onRevocation(message.getData()));
        dispatcher.subscribe("session.revoked");
        nats.flush(Duration.ofSeconds(2));
        return () -> nats.closeDispatcher(dispatcher);
    }

    @Bean ServiceRole serviceRole() { return ServiceRole.GATEWAY; }
}
