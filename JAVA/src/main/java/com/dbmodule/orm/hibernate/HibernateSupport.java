package com.dbmodule.orm.hibernate;

import com.dbmodule.DatabaseService;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link DatabaseService}의 커넥션 풀(DataSource)과 DB 방언(Dialect) 정보를 그대로 공유하여
 * Hibernate ORM(7.x) {@link SessionFactory}(및 표준 JPA {@code EntityManagerFactory})를
 * XML 설정 없이 코드로 간편하게 구성하는 브리지.
 */
public final class HibernateSupport {

    private HibernateSupport() {
    }

    public static Builder builder(DatabaseService databaseService) {
        return new Builder(databaseService);
    }

    /**
     * 엔티티 클래스 목록만으로 기본 설정의 {@link HibernateTemplate}을 즉시 생성합니다.
     */
    public static HibernateTemplate from(DatabaseService databaseService, Class<?>... entityClasses) {
        return builder(databaseService).addEntity(entityClasses).build();
    }

    public static final class Builder {
        private final DatabaseService databaseService;
        private final List<Class<?>> entityClasses = new ArrayList<>();
        private final List<String> hbmResources = new ArrayList<>();
        private final Map<String, Object> extraSettings = new LinkedHashMap<>();
        private String dialectClassName;
        private String ddlAuto = "none";
        private boolean showSql = false;
        private boolean formatSql = false;
        private int batchSize;

        private Builder(DatabaseService databaseService) {
            this.databaseService = Objects.requireNonNull(databaseService, "databaseService는 null일 수 없습니다.");
            this.dialectClassName = databaseService.getDatabaseType().hibernateDialectClassName();
            this.batchSize = Math.min(databaseService.getDefaultBatchSize(), 100);
        }

        public Builder addEntity(Class<?>... classes) {
            if (classes != null) {
                entityClasses.addAll(Arrays.asList(classes));
            }
            return this;
        }

        public Builder addMappingResource(String... resources) {
            if (resources != null) {
                hbmResources.addAll(Arrays.asList(resources));
            }
            return this;
        }

        /** Hibernate Dialect 클래스명을 명시적으로 재정의할 때 사용 */
        public Builder dialect(String dialectClassName) {
            this.dialectClassName = Objects.requireNonNull(dialectClassName);
            return this;
        }

        /** hibernate.hbm2ddl.auto 설정 (none, validate, update, create, create-drop) */
        public Builder ddlAuto(String ddlAuto) {
            this.ddlAuto = Objects.requireNonNull(ddlAuto);
            return this;
        }

        public Builder showSql(boolean showSql) {
            this.showSql = showSql;
            return this;
        }

        public Builder formatSql(boolean formatSql) {
            this.formatSql = formatSql;
            return this;
        }

        public Builder batchSize(int batchSize) {
            this.batchSize = Math.max(0, batchSize);
            return this;
        }

        public Builder property(String key, Object value) {
            extraSettings.put(Objects.requireNonNull(key), Objects.requireNonNull(value));
            return this;
        }

        public Builder properties(Map<String, Object> properties) {
            if (properties != null) {
                extraSettings.putAll(properties);
            }
            return this;
        }

        public SessionFactory buildSessionFactory() {
            Map<String, Object> settings = new LinkedHashMap<>();
            settings.put(AvailableSettings.JAKARTA_NON_JTA_DATASOURCE, databaseService.asDataSource());
            settings.put(AvailableSettings.DIALECT, dialectClassName);
            settings.put(AvailableSettings.HBM2DDL_AUTO, ddlAuto);
            settings.put(AvailableSettings.SHOW_SQL, showSql);
            settings.put(AvailableSettings.FORMAT_SQL, formatSql);
            if (batchSize > 0) {
                settings.put(AvailableSettings.STATEMENT_BATCH_SIZE, batchSize);
                settings.put(AvailableSettings.ORDER_INSERTS, true);
                settings.put(AvailableSettings.ORDER_UPDATES, true);
            }
            settings.putAll(extraSettings);

            StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
                    .applySettings(settings)
                    .build();

            try {
                var sources = new MetadataSources(registry);
                for (Class<?> entity : entityClasses) {
                    sources.addAnnotatedClass(entity);
                }
                for (String resource : hbmResources) {
                    sources.addResource(resource);
                }
                return sources.buildMetadata().buildSessionFactory();
            } catch (RuntimeException e) {
                StandardServiceRegistryBuilder.destroy(registry);
                throw e;
            }
        }

        public HibernateTemplate build() {
            return new HibernateTemplate(databaseService, buildSessionFactory());
        }
    }
}
