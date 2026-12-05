package com.dbmodule.orm.mybatis;

import com.dbmodule.DatabaseException;
import com.dbmodule.DatabaseService;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * {@link DatabaseService}의 커넥션 풀(DataSource) 및 DB 메타데이터를 공유하여
 * MyBatis {@link SqlSessionFactory}와 {@link MyBatisTemplate}을 간편하게 생성하는 브리지.
 * <p>
 * - {@code mapUnderscoreToCamelCase = true} 기본 활성화
 * - {@code databaseId} 자동 설정 (mssql, oracle, mysql, mariadb, postgresql, sqlite, h2)
 */
public final class MyBatisSupport {

    private MyBatisSupport() {
    }

    public static Builder builder(DatabaseService databaseService) {
        return new Builder(databaseService);
    }

    /**
     * 어노테이션 기반 매퍼 인터페이스만 등록하여 즉시 {@link MyBatisTemplate}을 생성합니다.
     */
    public static MyBatisTemplate from(DatabaseService databaseService, Class<?>... mapperClasses) {
        return builder(databaseService).addMapper(mapperClasses).build();
    }

    public static final class Builder {
        private final DatabaseService databaseService;
        private String environmentId = "default";
        private boolean mapUnderscoreToCamelCase = true;
        private Integer defaultFetchSize;
        private Integer defaultStatementTimeout;
        private final List<Class<?>> mapperClasses = new ArrayList<>();
        private final List<String> mapperPackages = new ArrayList<>();
        private final List<String> xmlMapperResources = new ArrayList<>();
        private final List<String> typeAliasPackages = new ArrayList<>();
        private final Map<String, Class<?>> typeAliases = new LinkedHashMap<>();
        private final List<Consumer<Configuration>> customizers = new ArrayList<>();

        private Builder(DatabaseService databaseService) {
            this.databaseService = Objects.requireNonNull(databaseService, "databaseService는 null일 수 없습니다.");
        }

        public Builder environmentId(String environmentId) {
            this.environmentId = Objects.requireNonNull(environmentId);
            return this;
        }

        public Builder mapUnderscoreToCamelCase(boolean enabled) {
            this.mapUnderscoreToCamelCase = enabled;
            return this;
        }

        public Builder defaultFetchSize(int fetchSize) {
            this.defaultFetchSize = fetchSize;
            return this;
        }

        public Builder defaultStatementTimeout(int timeoutSeconds) {
            this.defaultStatementTimeout = timeoutSeconds;
            return this;
        }

        public Builder addMapper(Class<?>... classes) {
            if (classes != null) {
                mapperClasses.addAll(Arrays.asList(classes));
            }
            return this;
        }

        public Builder addMappers(String packageName) {
            if (packageName != null && !packageName.isBlank()) {
                mapperPackages.add(packageName);
            }
            return this;
        }

        /**
         * 클래스패스 상의 MyBatis XML 매퍼 리소스 경로를 등록합니다 (예: "mappers/UserMapper.xml").
         */
        public Builder addXmlMapper(String... classpathResources) {
            if (classpathResources != null) {
                xmlMapperResources.addAll(Arrays.asList(classpathResources));
            }
            return this;
        }

        public Builder addTypeAliasesPackage(String packageName) {
            if (packageName != null && !packageName.isBlank()) {
                typeAliasPackages.add(packageName);
            }
            return this;
        }

        public Builder registerTypeAlias(Class<?> type) {
            Objects.requireNonNull(type);
            typeAliases.put(type.getSimpleName(), type);
            return this;
        }

        public Builder registerTypeAlias(String alias, Class<?> type) {
            typeAliases.put(Objects.requireNonNull(alias), Objects.requireNonNull(type));
            return this;
        }

        /**
         * MyBatis Configuration을 직접 커스터마이징하기 위한 훅을 등록합니다.
         */
        public Builder customize(Consumer<Configuration> customizer) {
            if (customizer != null) {
                customizers.add(customizer);
            }
            return this;
        }

        public SqlSessionFactory buildSqlSessionFactory() {
            var environment = new Environment(
                    environmentId,
                    new JdbcTransactionFactory(),
                    databaseService.asDataSource()
            );
            var configuration = new Configuration(environment);
            configuration.setMapUnderscoreToCamelCase(mapUnderscoreToCamelCase);
            configuration.setDatabaseId(databaseService.getDatabaseType().mybatisDatabaseId());

            if (defaultFetchSize != null) {
                configuration.setDefaultFetchSize(defaultFetchSize);
            }
            if (defaultStatementTimeout != null) {
                configuration.setDefaultStatementTimeout(defaultStatementTimeout);
            }

            for (String pkg : typeAliasPackages) {
                configuration.getTypeAliasRegistry().registerAliases(pkg);
            }
            typeAliases.forEach((alias, type) -> configuration.getTypeAliasRegistry().registerAlias(alias, type));

            for (Consumer<Configuration> customizer : customizers) {
                customizer.accept(configuration);
            }

            for (String pkg : mapperPackages) {
                configuration.addMappers(pkg);
            }
            for (Class<?> mapper : mapperClasses) {
                if (!configuration.hasMapper(mapper)) {
                    configuration.addMapper(mapper);
                }
            }
            for (String resource : xmlMapperResources) {
                loadXmlMapper(configuration, resource);
            }

            return new SqlSessionFactoryBuilder().build(configuration);
        }

        public MyBatisTemplate build() {
            return new MyBatisTemplate(databaseService, buildSqlSessionFactory());
        }

        private static void loadXmlMapper(Configuration configuration, String resource) {
            try (InputStream is = Resources.getResourceAsStream(resource)) {
                var builder = new XMLMapperBuilder(is, configuration, resource, configuration.getSqlFragments());
                builder.parse();
            } catch (IOException e) {
                throw new DatabaseException("MyBatis XML 매퍼 리소스를 로드할 수 없습니다: " + resource, e);
            }
        }
    }
}
