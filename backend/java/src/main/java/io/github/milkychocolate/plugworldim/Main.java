package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.CoreApplication;
import io.github.milkychocolate.plugworldim.gateway.GatewayApplication;
import java.util.Map;
import org.springframework.boot.SpringApplication;

public final class Main {
    private Main() { }

    public static void main(String[] args) throws Exception {
        ServiceRole role = ServiceRole.parse(args);
        Config config = Config.read(System.getenv("PWIM_CONFIG_FILE"));
        String port = System.getenv().getOrDefault("PWIM_LISTEN_PORT", "8080");
        int portNumber = Integer.parseInt(port);
        if (portNumber < 1 || portNumber > 65535) {
            throw new IllegalArgumentException("PWIM_LISTEN_PORT must be between 1 and 65535");
        }
        application(role, config, portNumber).run();
    }

    public static SpringApplication application(ServiceRole role, Config config, int port) {
        Class<?> entry = role == ServiceRole.CORE ? CoreApplication.class : GatewayApplication.class;
        SpringApplication app = new SpringApplication(entry);
        app.addInitializers(context -> context.getBeanFactory().registerSingleton("runtimeConfig", config));
        app.setDefaultProperties(Map.of(
                "server.port", port,
                "server.error.include-message", "never",
                "server.error.include-stacktrace", "never",
                "spring.main.banner-mode", "off"));
        return app;
    }
}
