package io.github.milkychocolate.plugworldim.core;

import io.github.milkychocolate.plugworldim.ServiceRole;
import io.github.milkychocolate.plugworldim.config.PersistenceConfiguration;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import io.github.milkychocolate.plugworldim.health.HealthController;
import javax.sql.DataSource;
import org.mybatis.spring.annotation.MapperScan;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, MybatisAutoConfiguration.class})
@Import({PersistenceConfiguration.class, HealthController.class})
@MapperScan(basePackageClasses = UserMapper.class)
public class CoreApplication {
    @Bean ServiceRole serviceRole() { return ServiceRole.CORE; }
    @Bean DataSourceTransactionManager transactionManager(DataSource db) {
        return new DataSourceTransactionManager(db);
    }
    @Bean TransactionTemplate transactionTemplate(DataSourceTransactionManager manager) {
        return new TransactionTemplate(manager);
    }
}
