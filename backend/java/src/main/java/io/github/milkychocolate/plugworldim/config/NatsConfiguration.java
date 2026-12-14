package io.github.milkychocolate.plugworldim.config;

import io.nats.client.Connection;
import io.nats.client.Nats;
import io.nats.client.Options;
import java.io.IOException;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!db-only")
public class NatsConfiguration {
    @Bean(destroyMethod = "close")
    Connection natsConnection(Config config) throws IOException, InterruptedException {
        // Fail fast at startup. Subsequent outages use automatic reconnect and DB reconciliation.
        var options = new Options.Builder().server(config.natsUrl)
                .connectionTimeout(Duration.ofSeconds(2))
                .maxReconnects(-1).reconnectWait(Duration.ofSeconds(2))
                .reconnectBufferSize(0).build();
        return Nats.connect(options);
    }
}
