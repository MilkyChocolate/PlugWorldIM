package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.CoreApplication;
import io.github.milkychocolate.plugworldim.core.im.Groups;
import io.github.milkychocolate.plugworldim.core.im.GroupsHttp;
import io.github.milkychocolate.plugworldim.core.im.RevocationPollingLifecycle;
import io.github.milkychocolate.plugworldim.core.persistence.GroupMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import io.github.milkychocolate.plugworldim.gateway.GatewayApplication;
import io.github.milkychocolate.plugworldim.gateway.persistence.GatewaySessionMapper;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

class RoleAssemblyTest {
    @TempDir Path directory;

    @Test void rejectsUnrecognizedAndMultipleRoles() {
        assertThat(ServiceRole.parse(new String[]{"core"})).isEqualTo(ServiceRole.CORE);
        assertThat(ServiceRole.parse(new String[]{"gateway"})).isEqualTo(ServiceRole.GATEWAY);
        for (String[] args : new String[][]{{}, {"worker"}, {"core", "gateway"}, {"CORE"}}) {
            assertThatThrownBy(() -> ServiceRole.parse(args)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @ParameterizedTest @EnumSource(ServiceRole.class)
    void isolatesMappersAndUsesOneDatasource(ServiceRole role) throws Exception {
        Config config = ConfigTest.config(directory);
        Class<?> entry = role == ServiceRole.CORE ? CoreApplication.class : GatewayApplication.class;
        new ApplicationContextRunner().withBean(Config.class, () -> config).withUserConfiguration(entry)
                .withPropertyValues("spring.profiles.active=db-only")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DataSource.class).hasSingleBean(SqlSessionFactory.class);
                    assertThat(context).doesNotHaveBean(RevocationPollingLifecycle.class);
                    var factory = context.getBean(SqlSessionFactory.class);
                    var settings = factory.getConfiguration();
                    assertThat(settings.getEnvironment().getDataSource()).isSameAs(context.getBean(DataSource.class));
                    assertThat(settings.getLocalCacheScope()).isEqualTo(LocalCacheScope.STATEMENT);
                    assertThat(settings.isCacheEnabled()).isFalse();
                    if (role == ServiceRole.CORE) {
                        assertThat(context).hasSingleBean(Groups.class).hasSingleBean(GroupsHttp.class)
                                .hasSingleBean(GroupMapper.class);
                        assertThat(context).hasSingleBean(io.github.milkychocolate.plugworldim.auth.RevocationWriter.class)
                                .hasSingleBean(io.github.milkychocolate.plugworldim.core.im.SpringRevocationTransactions.class);
                        assertThat(context).hasSingleBean(UserMapper.class).doesNotHaveBean(GatewaySessionMapper.class);
                        assertThat(settings.hasStatement(UserMapper.class.getName() + ".findById")).isTrue();
                        assertThat(settings.hasStatement(GatewaySessionMapper.class.getName() + ".findSlot")).isFalse();
                        var manager = context.getBean(DataSourceTransactionManager.class);
                        assertThat(manager.getDataSource()).isSameAs(context.getBean(DataSource.class));
                        assertThat(context.getBean(TransactionTemplate.class).getTransactionManager()).isSameAs(manager);
                    } else {
                        assertThat(context).doesNotHaveBean(Groups.class).doesNotHaveBean(GroupsHttp.class)
                                .doesNotHaveBean(GroupMapper.class);
                        assertThat(context).doesNotHaveBean(io.github.milkychocolate.plugworldim.auth.RevocationWriter.class)
                                .doesNotHaveBean(io.github.milkychocolate.plugworldim.core.im.SpringRevocationTransactions.class);
                        assertThat(context).hasSingleBean(GatewaySessionMapper.class).doesNotHaveBean(UserMapper.class);
                        assertThat(context).doesNotHaveBean(DataSourceTransactionManager.class).doesNotHaveBean(TransactionTemplate.class);
                        assertThat(settings.hasStatement(GatewaySessionMapper.class.getName() + ".findSlot")).isTrue();
                        assertThat(settings.hasStatement(UserMapper.class.getName() + ".findById")).isFalse();
                        settings.getMappedStatements().forEach(statement ->
                                assertThat(statement.getSqlCommandType()).isEqualTo(org.apache.ibatis.mapping.SqlCommandType.SELECT));
                    }
                });
    }

    @ParameterizedTest @EnumSource(ServiceRole.class)
    void startsHttpRoleAndReportsUnavailableDatabase(ServiceRole role) throws Exception {
        try (var context = Main.application(role, ConfigTest.config(directory), 0).run()) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/__infra/health"))
                    .timeout(java.time.Duration.ofSeconds(15)).GET().build();
            var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body()).contains("DOWN", role.id()).doesNotContain("password", "test_user");
        }
    }
}
