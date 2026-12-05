package com.dbmodule;

import com.zaxxer.hikari.HikariConfig;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 통합 데이터베이스 연결 및 커넥션 풀(HikariCP) 설정.
 */
public final class DatabaseConfig {

    private final DatabaseType type;
    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final boolean usePool;
    private final String poolName;
    private final int maximumPoolSize;
    private final int minimumIdle;
    private final long connectionTimeoutMs;
    private final long idleTimeoutMs;
    private final long maxLifetimeMs;
    private final int defaultQueryTimeoutSeconds;
    private final int defaultBatchSize;
    private final Map<String, String> dataSourceProperties;

    private DatabaseConfig(Builder builder) {
        String resolvedUrl = builder.jdbcUrl;
        DatabaseType resolvedType = builder.type;

        if (resolvedUrl == null || resolvedUrl.isBlank()) {
            if (resolvedType == null) {
                throw new IllegalArgumentException("jdbcUrl 또는 databaseType 중 하나는 반드시 지정해야 합니다.");
            }
            resolvedUrl = resolvedType.buildJdbcUrl(
                    builder.host,
                    builder.port,
                    builder.database,
                    builder.oracleServiceName
            );
        } else if (resolvedType == null) {
            resolvedType = DatabaseType.detectFromUrl(resolvedUrl);
        }

        this.type = resolvedType;
        this.jdbcUrl = resolvedUrl;
        this.username = builder.username;
        this.password = builder.password;
        this.usePool = builder.usePool;
        this.poolName = builder.poolName;
        this.maximumPoolSize = builder.maximumPoolSize != null
                ? builder.maximumPoolSize
                : (resolvedType == DatabaseType.SQLITE ? 1 : 10);
        this.minimumIdle = builder.minimumIdle;
        this.connectionTimeoutMs = builder.connectionTimeoutMs;
        this.idleTimeoutMs = builder.idleTimeoutMs;
        this.maxLifetimeMs = builder.maxLifetimeMs;
        this.defaultQueryTimeoutSeconds = builder.defaultQueryTimeoutSeconds;
        this.defaultBatchSize = builder.defaultBatchSize;
        this.dataSourceProperties = Collections.unmodifiableMap(new LinkedHashMap<>(builder.dataSourceProperties));
    }

    public static DatabaseConfig of(String jdbcUrl) {
        return builder().url(jdbcUrl).build();
    }

    public static DatabaseConfig of(String jdbcUrl, String username, String password) {
        return builder().url(jdbcUrl).username(username).password(password).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static Builder builder(DatabaseType type) {
        return new Builder().type(type);
    }

    public DatabaseType type() {
        return type;
    }

    public String jdbcUrl() {
        return jdbcUrl;
    }

    public String username() {
        return username;
    }

    public String password() {
        return password;
    }

    public boolean usePool() {
        return usePool;
    }

    public String poolName() {
        return poolName;
    }

    public int maximumPoolSize() {
        return maximumPoolSize;
    }

    public int minimumIdle() {
        return minimumIdle;
    }

    public long connectionTimeoutMs() {
        return connectionTimeoutMs;
    }

    public long idleTimeoutMs() {
        return idleTimeoutMs;
    }

    public long maxLifetimeMs() {
        return maxLifetimeMs;
    }

    public int defaultQueryTimeoutSeconds() {
        return defaultQueryTimeoutSeconds;
    }

    public int defaultBatchSize() {
        return defaultBatchSize;
    }

    public Map<String, String> dataSourceProperties() {
        return dataSourceProperties;
    }

    /**
     * 현재 설정을 기반으로 HikariCP 설정 객체를 생성합니다.
     */
    public HikariConfig toHikariConfig() {
        var hc = new HikariConfig();
        hc.setJdbcUrl(jdbcUrl);
        hc.setDriverClassName(type.driverClassName());

        if (username != null) {
            hc.setUsername(username);
        }
        if (password != null) {
            hc.setPassword(password);
        }
        if (poolName != null && !poolName.isBlank()) {
            hc.setPoolName(poolName);
        } else {
            hc.setPoolName("dbmodule-" + type.name().toLowerCase());
        }

        hc.setMaximumPoolSize(maximumPoolSize);
        if (minimumIdle >= 0) {
            hc.setMinimumIdle(minimumIdle);
        }
        hc.setConnectionTimeout(connectionTimeoutMs);
        hc.setIdleTimeout(idleTimeoutMs);
        hc.setMaxLifetime(maxLifetimeMs);

        if (type == DatabaseType.SQLITE) {
            hc.setConnectionTestQuery(type.validationQuery());
        }

        dataSourceProperties.forEach(hc::addDataSourceProperty);
        return hc;
    }

    public static final class Builder {
        private DatabaseType type;
        private String jdbcUrl;
        private String host;
        private int port;
        private String database;
        private boolean oracleServiceName = true;
        private String username;
        private String password;
        private boolean usePool = true;
        private String poolName;
        private Integer maximumPoolSize;
        private int minimumIdle = -1;
        private long connectionTimeoutMs = 30_000L;
        private long idleTimeoutMs = 600_000L;
        private long maxLifetimeMs = 1_800_000L;
        private int defaultQueryTimeoutSeconds = 30;
        private int defaultBatchSize = 1000;
        private final Map<String, String> dataSourceProperties = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder type(DatabaseType type) {
            this.type = Objects.requireNonNull(type, "type은 null일 수 없습니다.");
            return this;
        }

        public Builder url(String jdbcUrl) {
            this.jdbcUrl = jdbcUrl;
            return this;
        }

        public Builder host(String host) {
            this.host = host;
            return this;
        }

        public Builder port(int port) {
            this.port = port;
            return this;
        }

        public Builder database(String database) {
            this.database = database;
            return this;
        }

        /** Oracle 서비스명 방식 (jdbc:oracle:thin:@//host:port/serviceName) */
        public Builder oracleServiceName(String serviceName) {
            this.type = DatabaseType.ORACLE;
            this.database = serviceName;
            this.oracleServiceName = true;
            return this;
        }

        /** Oracle SID 방식 (jdbc:oracle:thin:@host:port:sid) */
        public Builder oracleSid(String sid) {
            this.type = DatabaseType.ORACLE;
            this.database = sid;
            this.oracleServiceName = false;
            return this;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder password(String password) {
            this.password = password;
            return this;
        }

        public Builder usePool(boolean usePool) {
            this.usePool = usePool;
            return this;
        }

        public Builder poolName(String poolName) {
            this.poolName = poolName;
            return this;
        }

        public Builder maximumPoolSize(int maximumPoolSize) {
            if (maximumPoolSize <= 0) {
                throw new IllegalArgumentException("maximumPoolSize는 1 이상이어야 합니다.");
            }
            this.maximumPoolSize = maximumPoolSize;
            return this;
        }

        public Builder minimumIdle(int minimumIdle) {
            if (minimumIdle < 0) {
                throw new IllegalArgumentException("minimumIdle은 0 이상이어야 합니다.");
            }
            this.minimumIdle = minimumIdle;
            return this;
        }

        public Builder connectionTimeoutMs(long connectionTimeoutMs) {
            this.connectionTimeoutMs = connectionTimeoutMs;
            return this;
        }

        public Builder idleTimeoutMs(long idleTimeoutMs) {
            this.idleTimeoutMs = idleTimeoutMs;
            return this;
        }

        public Builder maxLifetimeMs(long maxLifetimeMs) {
            this.maxLifetimeMs = maxLifetimeMs;
            return this;
        }

        public Builder defaultQueryTimeoutSeconds(int seconds) {
            this.defaultQueryTimeoutSeconds = Math.max(0, seconds);
            return this;
        }

        public Builder defaultBatchSize(int batchSize) {
            if (batchSize <= 0) {
                throw new IllegalArgumentException("defaultBatchSize는 1 이상이어야 합니다.");
            }
            this.defaultBatchSize = batchSize;
            return this;
        }

        public Builder property(String key, String value) {
            this.dataSourceProperties.put(Objects.requireNonNull(key), Objects.requireNonNull(value));
            return this;
        }

        public Builder properties(Map<String, String> properties) {
            if (properties != null) {
                this.dataSourceProperties.putAll(properties);
            }
            return this;
        }

        public DatabaseConfig build() {
            return new DatabaseConfig(this);
        }
    }
}
