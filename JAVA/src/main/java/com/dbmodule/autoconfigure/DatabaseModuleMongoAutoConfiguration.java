package com.dbmodule.autoconfigure;

import com.dbmodule.DatabaseRegistry;
import com.dbmodule.nosql.mongodb.MongoService;
import com.mongodb.client.MongoClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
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

import java.util.Map;

/**
 * {@code dbmodule.mongodb.*} 프로퍼티가 정의된 경우, Spring Boot 4의
 * {@code MongoAutoConfiguration} / {@code DataMongoAutoConfiguration}보다 먼저 실행되어
 * {@link MongoService}와 {@link MongoClient} 빈을 자동 등록합니다.
 * <p>
 * 등록된 기본 {@link MongoClient}는 Spring Data MongoDB({@code MongoTemplate}, {@code MongoRepository})가
 * 그대로 자동 인식하여 동일 커넥션 풀을 공유합니다.
 */
@AutoConfiguration(
        after = DatabaseModuleDataSourceAutoConfiguration.class,
        beforeName = {
                "org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration",
                "org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration"
        }
)
@ConditionalOnClass(MongoClient.class)
@EnableConfigurationProperties(DatabaseModuleProperties.class)
@ConditionalOnProperty(prefix = "dbmodule", name = "enabled", havingValue = "true", matchIfMissing = true)
@Conditional(DatabaseModuleMongoAutoConfiguration.HasConfiguredMongoCondition.class)
public class DatabaseModuleMongoAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(DatabaseRegistry.class)
    public DatabaseRegistry databaseRegistry(DatabaseModuleProperties properties) {
        var registry = new DatabaseRegistry();
        properties.getMongodb().forEach((name, mongoProps) ->
                registry.registerMongo(name, mongoProps.toMongoConfig(name))
        );
        return registry;
    }

    @Bean(destroyMethod = "")
    @Primary
    @ConditionalOnMissingBean(MongoService.class)
    public MongoService primaryMongoService(
            DatabaseRegistry registry,
            DatabaseModuleProperties properties
    ) {
        properties.getMongodb().forEach((name, mongoProps) -> {
            if (!registry.containsMongo(name)) {
                registry.registerMongo(name, mongoProps.toMongoConfig(name));
            }
        });
        String primaryName = properties.resolvePrimaryMongoName();
        return registry.getMongo(primaryName);
    }

    @Bean(destroyMethod = "")
    @Primary
    @ConditionalOnMissingBean(MongoClient.class)
    public MongoClient primaryMongoClient(MongoService primaryMongoService) {
        return primaryMongoService.mongoClient();
    }

    static final class HasConfiguredMongoCondition extends SpringBootCondition {
        @Override
        public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Map<String, Object> mongodb = Binder.get(context.getEnvironment())
                    .bind("dbmodule.mongodb", Bindable.mapOf(String.class, Object.class))
                    .orElse(Map.of());
            if (!mongodb.isEmpty()) {
                return ConditionOutcome.match("dbmodule.mongodb 설정이 " + mongodb.size() + "건 감지되었습니다.");
            }
            return ConditionOutcome.noMatch("dbmodule.mongodb 설정이 비어 있습니다.");
        }
    }
}
