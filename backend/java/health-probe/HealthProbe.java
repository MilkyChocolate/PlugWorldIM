import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;

/** Image-local readiness probe. Deliberately independent of application dependencies and secrets. */
public final class HealthProbe {
    private HealthProbe() { }

    public static void main(String[] args) {
        System.exit(check());
    }

    private static int check() {
        String configured = System.getenv("PWIM_LISTEN_PORT");
        String value = configured == null ? "8080" : configured;
        if (!value.matches("[0-9]{1,5}")) return 2;
        int port = Integer.parseInt(value);
        if (port < 1 || port > 65535) return 2;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(
                    "http://127.0.0.1:" + port + "/__infra/health").toURL().openConnection(Proxy.NO_PROXY);
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(1000);
            connection.setReadTimeout(7000);
            return connection.getResponseCode() == 200 ? 0 : 1;
        } catch (IOException | IllegalArgumentException | SecurityException unavailable) {
            // Docker stores probe output. Never expose response bodies, credentials or driver errors.
            return 1;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
