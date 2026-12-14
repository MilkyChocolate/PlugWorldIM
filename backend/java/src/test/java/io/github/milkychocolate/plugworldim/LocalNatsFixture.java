package io.github.milkychocolate.plugworldim;

import java.nio.file.*;
import java.time.Duration;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Each test owns its loopback broker, including across a restart on the same port. */
abstract class LocalNatsFixture {
    @TempDir Path directory;
    private Process broker;
    private int port = -1;

    final void startBroker() throws Exception {
        var log = Files.createTempFile(directory, "broker-", ".log");
        broker = new ProcessBuilder(System.getProperty("nats.server"), "-a", "127.0.0.1", "-p", String.valueOf(port))
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        var address = Pattern.compile("Listening for client connections on 127[.]0[.]0[.]1:([0-9]+)");
        await().atMost(Duration.ofSeconds(10)).until(() -> Files.readString(log).contains("Server is ready"));
        var match = address.matcher(Files.readString(log));
        assertThat(match.find()).isTrue();
        port = Integer.parseInt(match.group(1));
    }

    @AfterEach final void stopBroker() throws Exception {
        if (broker != null) broker.destroyForcibly().waitFor();
    }

    final String natsUrl() {
        return "nats://127.0.0.1:" + port;
    }
}
