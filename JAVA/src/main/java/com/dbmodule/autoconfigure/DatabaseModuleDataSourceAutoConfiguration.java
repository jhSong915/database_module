package com.dbmodule.autoconfigure;

import com.dbmodule.DatabaseRegistry;
import com.dbmodule.DatabaseService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Primary;
import org.springframework.core.type.AnnotatedTypeMetadata;

import javax.sql.DataSource;
import java.util.Map;

/**
 * {@code dbmodule.databases.*} 프로퍼티가 정의된 경우, Spring Boot 4의
 * {@code DataSourceAutoConfiguration}보다 먼저 실행되어 {@link DatabaseRegistry}와
 * 기본({@code primary}) {@link DataSource}를 자동 등록합니다.
 * <p>
 * 등록된 기본 {@link DataSource}는 Spring Data JPA(Hibernate 7)와 MyBatis 4 Starter가
 * 그대로 자동 인식하여 공유합니다.
 */
@AutoConfiguration(beforeName = "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")
@EnableConfigurationProperties(DatabaseModuleProperties.class)
@ConditionalOnProperty(prefix = "dbmodule", name = "enabled", havingValue = "true", matchIfMissing = true)
@Conditional(DatabaseModuleDataSourceAutoConfiguration.HasConfiguredDatabasesCondition.class)
public class DatabaseModuleDataSourceAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(DatabaseRegistry.class)
    public DatabaseRegistry databaseRegistry(DatabaseModuleProperties properties) {
        var registry = new DatabaseRegistry();
        properties.getDatabases().forEach((name, instanceProps) ->
                registry.register(name, instanceProps.toDatabaseConfig(name))
        );
        properties.getMongodb().forEach((name, mongoProps) ->
                registry.registerMongo(name, mongoProps.toMongoConfig(name))
        );
        return registry;
    }

    @Bean(destroyMethod = "")
    @Primary
    @ConditionalOnMissingBean(DatabaseService.class)
    public DatabaseService primaryDatabaseService(
            DatabaseRegistry registry,
            DatabaseModuleProperties properties
    ) {
        String primaryName = properties.resolvePrimaryName();
        return registry.get(primaryName);
    }

    @Bean(destroyMethod = "")
    @Primary
    @ConditionalOnMissingBean(DataSource.class)
    public DataSource primaryDataSource(DatabaseService primaryDatabaseService) {
        return primaryDatabaseService.asDataSource();
    }

    static final class HasConfiguredDatabasesCondition extends SpringBootCondition {
        @Override
        public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Map<String, Object> databases = Binder.get(context.getEnvironment())
                    .bind("dbmodule.databases", Bindable.mapOf(String.class, Object.class))
                    .orElse(Map.of());
            if (!databases.isEmpty()) {
                return ConditionOutcome.match("dbmodule.databases 설정이 " + databases.size() + "건 감지되었습니다.");
            }
            return ConditionOutcome.noMatch("dbmodule.databases 설정이 비어 있습니다.");
        }
    }
}
