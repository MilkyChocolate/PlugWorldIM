package io.github.milkychocolate.plugworldim.config;

import io.github.milkychocolate.plugworldim.ServiceRole;
import io.github.milkychocolate.plugworldim.persistence.UuidTypeHandler;
import javax.sql.DataSource;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@Configuration(proxyBeanMethods = false)
public class PersistenceConfiguration {
    @Bean
    DataSource dataSource(Config config) {
        PGSimpleDataSource db = new PGSimpleDataSource();
        db.setServerNames(new String[]{config.postgresHost});
        db.setPortNumbers(new int[]{config.postgresPort});
        db.setDatabaseName(config.postgresDatabase);
        db.setUser(config.postgresUser);
        db.setPassword(config.databasePassword());
        db.setConnectTimeout(5);
        db.setSocketTimeout(10);
        return db;
    }

    @Bean
    SqlSessionFactory sqlSessionFactory(DataSource db, ServiceRole role) throws Exception {
        var settings = new org.apache.ibatis.session.Configuration();
        settings.setLocalCacheScope(LocalCacheScope.STATEMENT);
        settings.setCacheEnabled(false);
        settings.setDefaultStatementTimeout(10);
        settings.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        var resources = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:mappers/" + role.id() + "/*.xml");
        if (resources.length == 0) {
            throw new IllegalStateException("No Mapper XML packaged for role " + role.id());
        }
        SqlSessionFactoryBean factory = new SqlSessionFactoryBean();
        factory.setDataSource(db);
        factory.setConfiguration(settings);
        factory.setMapperLocations(resources);
        return factory.getObject();
    }

    @Bean
    SqlSessionTemplate sqlSessionTemplate(SqlSessionFactory factory) {
        return new SqlSessionTemplate(factory);
    }
}
