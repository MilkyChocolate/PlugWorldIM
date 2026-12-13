package io.github.milkychocolate.plugworldim.health;

import io.github.milkychocolate.plugworldim.ServiceRole;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class HealthController {
    private final DataSource database;
    private final ServiceRole role;

    public HealthController(DataSource database, ServiceRole role) {
        this.database = database;
        this.role = role;
    }

    /** Readiness for the current assembly stage; does not certify business capabilities. */
    @GetMapping("/__infra/health")
    public ResponseEntity<Map<String, String>> health() {
        try (var connection = database.getConnection()) {
            if (connection.isValid(2)) {
                return ResponseEntity.ok(Map.of("role", role.id(), "database", "UP"));
            }
        } catch (java.sql.SQLException unavailable) {
            // Do not publish connection details or credentials in readiness responses.
        }
        return ResponseEntity.status(503).body(Map.of("role", role.id(), "database", "DOWN"));
    }
}
