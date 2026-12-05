package com.dbmodule.autoconfigure;

import com.dbmodule.DatabaseRegistry;
import com.dbmodule.DatabaseService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import javax.sql.DataSource;
import java.sql.SQLException;

/**
 * {@code dbmodule.databases.*} 대신 Spring Boot 표준 {@code spring.datasource.*}를 사용하는 경우,
 * Spring Boot 4가 생성한 {@link DataSource}를 자동으로 감싸 {@link DatabaseService}와
 * {@link DatabaseRegistry} 빈을 제공합니다.
 */
@AutoConfiguration(after = DatabaseModuleDataSourceAutoConfiguration.class,
        afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@EnableConfigurationProperties(DatabaseModuleProperties.class)
@ConditionalOnProperty(prefix = "dbmodule", name = "enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(DataSource.class)
public class DatabaseModuleAutoConfiguration {

    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean(DatabaseService.class)
    public DatabaseService databaseService(DataSource dataSource) throws SQLException {
        return DatabaseService.of(dataSource);
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(DatabaseRegistry.class)
    public DatabaseRegistry databaseRegistry(
            DatabaseService databaseService,
            DatabaseModuleProperties properties
    ) {
        var registry = new DatabaseRegistry().register("default", databaseService);
        properties.getMongodb().forEach((name, mongoProps) ->
                registry.registerMongo(name, mongoProps.toMongoConfig(name))
        );
        return registry;
    }
}
