package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.health.HealthController;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class HealthControllerTest {
    @Test void closesValidatedConnection() throws Exception {
        DataSource database = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(database.getConnection()).thenReturn(connection);
        when(connection.isValid(2)).thenReturn(true);
        var response = new HealthController(database, ServiceRole.CORE).health();
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsEntry("database", "UP");
        verify(connection).close();
    }

    @Test void doesNotExposeDatabaseFailures() throws Exception {
        DataSource database = mock(DataSource.class);
        when(database.getConnection()).thenThrow(new SQLException("secret connection information"));
        var response = new HealthController(database, ServiceRole.GATEWAY).health();
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().toString()).doesNotContain("secret");
    }
}
