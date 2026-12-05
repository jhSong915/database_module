package com.dbmodule.autoconfigure;

import com.dbmodule.DatabaseConfig;
import com.dbmodule.DatabaseType;
import com.dbmodule.nosql.mongodb.MongoConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spring Boot 4.x {@code application.yml} / {@code application.properties} 바인딩 프로퍼티.
 *
 * <pre>{@code
 * dbmodule:
 *   primary: oracle
 *   databases:
 *     oracle:
 *       host: db.internal
 *       port: 1521
 *       oracle-service-name: ORCLPDB1
 *       username: app
 *       password: secret
 *     mariadb:
 *       url: jdbc:mariadb://localhost:3306/shop
 *       username: shop
 *       password: secret
 * }</pre>
 */
@ConfigurationProperties(prefix = "dbmodule")
public class DatabaseModuleProperties {

    /** 모듈 자동 구성 활성화 여부 */
    private boolean enabled = true;

    /** 다중 DB 등록 시 기본(@Primary) DatabaseService 및 DataSource로 노출할 DB 이름 */
    private String primary;

    /** 이름으로 구분되는 다중 RDBMS 설정 맵 */
    private Map<String, DatabaseInstanceProperties> databases = new LinkedHashMap<>();

    /** 다중 MongoDB 등록 시 기본(@Primary) MongoService 및 MongoClient로 노출할 이름 */
    private String primaryMongo;

    /** 이름으로 구분되는 다중 MongoDB 설정 맵 */
    private Map<String, MongoInstanceProperties> mongodb = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getPrimary() {
        return primary;
    }

    public void setPrimary(String primary) {
        this.primary = primary;
    }

    public Map<String, DatabaseInstanceProperties> getDatabases() {
        return databases;
    }

    public void setDatabases(Map<String, DatabaseInstanceProperties> databases) {
        this.databases = databases != null ? databases : new LinkedHashMap<>();
    }

    public String getPrimaryMongo() {
        return primaryMongo;
    }

    public void setPrimaryMongo(String primaryMongo) {
        this.primaryMongo = primaryMongo;
    }

    public Map<String, MongoInstanceProperties> getMongodb() {
        return mongodb;
    }

    public void setMongodb(Map<String, MongoInstanceProperties> mongodb) {
        this.mongodb = mongodb != null ? mongodb : new LinkedHashMap<>();
    }

    /**
     * primaryMongo 이름이 명시되어 있으면 해당 이름을, 아니면 첫 번째 등록 MongoDB 이름을 반환합니다.
     */
    public String resolvePrimaryMongoName() {
        if (mongodb.isEmpty()) {
            return null;
        }
        if (primaryMongo != null && !primaryMongo.isBlank()) {
            if (!mongodb.containsKey(primaryMongo)) {
                throw new IllegalArgumentException(
                        "dbmodule.primary-mongo='%s'에 해당하는 항목이 dbmodule.mongodb에 존재하지 않습니다. 등록된 항목: %s"
                                .formatted(primaryMongo, mongodb.keySet())
                );
            }
            return primaryMongo;
        }
        return mongodb.keySet().iterator().next();
    }

    /**
     * primary 이름이 명시되어 있으면 해당 이름을, 아니면 첫 번째 등록 DB 이름을 반환합니다.
     */
    public String resolvePrimaryName() {
        if (databases.isEmpty()) {
            return null;
        }
        if (primary != null && !primary.isBlank()) {
            if (!databases.containsKey(primary)) {
                throw new IllegalArgumentException(
                        "dbmodule.primary='%s'에 해당하는 항목이 dbmodule.databases에 존재하지 않습니다. 등록된 항목: %s"
                                .formatted(primary, databases.keySet())
                );
            }
            return primary;
        }
        return databases.keySet().iterator().next();
    }

    public static class DatabaseInstanceProperties {
        private DatabaseType type;
        private String url;
        private String host;
        private int port;
        private String database;
        private String oracleServiceName;
        private String oracleSid;
        private String username;
        private String password;
        private boolean usePool = true;
        private String poolName;
        private Integer maximumPoolSize;
        private Integer minimumIdle;
        private long connectionTimeoutMs = 30_000L;
        private long idleTimeoutMs = 600_000L;
        private long maxLifetimeMs = 1_800_000L;
        private int defaultQueryTimeoutSeconds = 30;
        private int defaultBatchSize = 1000;
        private Map<String, String> properties = new LinkedHashMap<>();

        public DatabaseConfig toDatabaseConfig(String name) {
            DatabaseConfig.Builder builder = DatabaseConfig.builder();
            if (type != null) {
                builder.type(type);
            }
            if (url != null && !url.isBlank()) {
                builder.url(url);
            }
            if (host != null && !host.isBlank()) {
                builder.host(host);
            }
            if (port > 0) {
                builder.port(port);
            }
            if (database != null && !database.isBlank()) {
                builder.database(database);
            }
            if (oracleServiceName != null && !oracleServiceName.isBlank()) {
                builder.oracleServiceName(oracleServiceName);
            } else if (oracleSid != null && !oracleSid.isBlank()) {
                builder.oracleSid(oracleSid);
            }
            if (username != null) {
                builder.username(username);
            }
            if (password != null) {
                builder.password(password);
            }
            builder.usePool(usePool);
            builder.poolName((poolName != null && !poolName.isBlank()) ? poolName : "dbmodule-" + name);
            if (maximumPoolSize != null) {
                builder.maximumPoolSize(maximumPoolSize);
            }
            if (minimumIdle != null) {
                builder.minimumIdle(minimumIdle);
            }
            builder.connectionTimeoutMs(connectionTimeoutMs);
            builder.idleTimeoutMs(idleTimeoutMs);
            builder.maxLifetimeMs(maxLifetimeMs);
            builder.defaultQueryTimeoutSeconds(defaultQueryTimeoutSeconds);
            builder.defaultBatchSize(defaultBatchSize);
            if (!properties.isEmpty()) {
                builder.properties(properties);
            }
            return builder.build();
        }

        public DatabaseType getType() { return type; }
        public void setType(DatabaseType type) { this.type = type; }
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public String getDatabase() { return database; }
        public void setDatabase(String database) { this.database = database; }
        public String getOracleServiceName() { return oracleServiceName; }
        public void setOracleServiceName(String oracleServiceName) { this.oracleServiceName = oracleServiceName; }
        public String getOracleSid() { return oracleSid; }
        public void setOracleSid(String oracleSid) { this.oracleSid = oracleSid; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public boolean isUsePool() { return usePool; }
        public void setUsePool(boolean usePool) { this.usePool = usePool; }
        public String getPoolName() { return poolName; }
        public void setPoolName(String poolName) { this.poolName = poolName; }
        public Integer getMaximumPoolSize() { return maximumPoolSize; }
        public void setMaximumPoolSize(Integer maximumPoolSize) { this.maximumPoolSize = maximumPoolSize; }
        public Integer getMinimumIdle() { return minimumIdle; }
        public void setMinimumIdle(Integer minimumIdle) { this.minimumIdle = minimumIdle; }
        public long getConnectionTimeoutMs() { return connectionTimeoutMs; }
        public void setConnectionTimeoutMs(long connectionTimeoutMs) { this.connectionTimeoutMs = connectionTimeoutMs; }
        public long getIdleTimeoutMs() { return idleTimeoutMs; }
        public void setIdleTimeoutMs(long idleTimeoutMs) { this.idleTimeoutMs = idleTimeoutMs; }
        public long getMaxLifetimeMs() { return maxLifetimeMs; }
        public void setMaxLifetimeMs(long maxLifetimeMs) { this.maxLifetimeMs = maxLifetimeMs; }
        public int getDefaultQueryTimeoutSeconds() { return defaultQueryTimeoutSeconds; }
        public void setDefaultQueryTimeoutSeconds(int defaultQueryTimeoutSeconds) { this.defaultQueryTimeoutSeconds = defaultQueryTimeoutSeconds; }
        public int getDefaultBatchSize() { return defaultBatchSize; }
        public void setDefaultBatchSize(int defaultBatchSize) { this.defaultBatchSize = defaultBatchSize; }
        public Map<String, String> getProperties() { return properties; }
        public void setProperties(Map<String, String> properties) { this.properties = properties != null ? properties : new LinkedHashMap<>(); }
    }

    public static class MongoInstanceProperties {
        private String uri;
        private String host;
        private int port = MongoConfig.DEFAULT_PORT;
        private String database;
        private String username;
        private String password;
        private String authSource = "admin";
        private String applicationName;
        private int maxPoolSize = 20;
        private int minPoolSize = 0;
        private int connectTimeoutMs = 10_000;
        private int readTimeoutMs = 30_000;
        private int serverSelectionTimeoutMs = 10_000;

        public MongoConfig toMongoConfig(String name) {
            MongoConfig.Builder builder = MongoConfig.builder();
            if (uri != null && !uri.isBlank()) {
                builder.uri(uri);
            }
            if (host != null && !host.isBlank()) {
                builder.host(host);
            }
            if (port > 0) {
                builder.port(port);
            }
            if (database != null && !database.isBlank()) {
                builder.database(database);
            }
            if (username != null) {
                builder.username(username);
            }
            if (password != null) {
                builder.password(password);
            }
            if (authSource != null && !authSource.isBlank()) {
                builder.authSource(authSource);
            }
            builder.applicationName((applicationName != null && !applicationName.isBlank()) ? applicationName : "dbmodule-" + name);
            builder.maxPoolSize(maxPoolSize);
            builder.minPoolSize(minPoolSize);
            builder.connectTimeoutMs(connectTimeoutMs);
            builder.readTimeoutMs(readTimeoutMs);
            builder.serverSelectionTimeoutMs(serverSelectionTimeoutMs);
            return builder.build();
        }

        public String getUri() { return uri; }
        public void setUri(String uri) { this.uri = uri; }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public String getDatabase() { return database; }
        public void setDatabase(String database) { this.database = database; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getAuthSource() { return authSource; }
        public void setAuthSource(String authSource) { this.authSource = authSource; }
        public String getApplicationName() { return applicationName; }
        public void setApplicationName(String applicationName) { this.applicationName = applicationName; }
        public int getMaxPoolSize() { return maxPoolSize; }
        public void setMaxPoolSize(int maxPoolSize) { this.maxPoolSize = maxPoolSize; }
        public int getMinPoolSize() { return minPoolSize; }
        public void setMinPoolSize(int minPoolSize) { this.minPoolSize = minPoolSize; }
        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
        public int getServerSelectionTimeoutMs() { return serverSelectionTimeoutMs; }
        public void setServerSelectionTimeoutMs(int serverSelectionTimeoutMs) { this.serverSelectionTimeoutMs = serverSelectionTimeoutMs; }
    }
}
