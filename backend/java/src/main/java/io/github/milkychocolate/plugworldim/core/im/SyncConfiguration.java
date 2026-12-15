package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.core.persistence.SyncMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/** Imported explicitly by Core, never by Gateway. */
@Configuration(proxyBeanMethods = false)
public class SyncConfiguration {
    @Bean SyncService syncService(SyncMapper mapper, UserMapper users, AuthService auth,
                                   SyncCursor cursors, DataSourceTransactionManager manager) {
        return new SyncService(mapper, users, auth, cursors, manager);
    }
}
