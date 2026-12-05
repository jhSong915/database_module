package com.dbmodule.nosql.mongodb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * MongoDB 연결 및 커넥션 풀 설정.
 */
public final class MongoConfig {

    public static final int DEFAULT_PORT = 27017;

    private final String uri;
    private final String database;
    private final String applicationName;
    private final int maxPoolSize;
    private final int minPoolSize;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final int serverSelectionTimeoutMs;

    private MongoConfig(Builder builder) {
        String resolvedUri = builder.uri;
        if (resolvedUri == null || resolvedUri.isBlank()) {
            resolvedUri = buildUri(
                    builder.host,
                    builder.port > 0 ? builder.port : DEFAULT_PORT,
                    builder.database,
                    builder.username,
                    builder.password,
                    builder.authSource
            );
        }

        ConnectionString cs = new ConnectionString(resolvedUri);
        String resolvedDb = (builder.database != null && !builder.database.isBlank())
                ? builder.database
                : cs.getDatabase();

        if (resolvedDb == null || resolvedDb.isBlank()) {
            throw new IllegalArgumentException("MongoDB database 이름은 URI 또는 database()로 반드시 지정해야 합니다.");
        }

        this.uri = resolvedUri;
        this.database = resolvedDb;
        this.applicationName = builder.applicationName;
        this.maxPoolSize = builder.maxPoolSize;
        this.minPoolSize = builder.minPoolSize;
        this.connectTimeoutMs = builder.connectTimeoutMs;
        this.readTimeoutMs = builder.readTimeoutMs;
        this.serverSelectionTimeoutMs = builder.serverSelectionTimeoutMs;
    }

    public static MongoConfig of(String uri) {
        return builder().uri(uri).build();
    }

    public static MongoConfig of(String uri, String database) {
        return builder().uri(uri).database(database).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public String uri() {
        return uri;
    }

    public String database() {
        return database;
    }

    public String applicationName() {
        return applicationName;
    }

    public int maxPoolSize() {
        return maxPoolSize;
    }

    public int minPoolSize() {
        return minPoolSize;
    }

    public int connectTimeoutMs() {
        return connectTimeoutMs;
    }

    public int readTimeoutMs() {
        return readTimeoutMs;
    }

    public int serverSelectionTimeoutMs() {
        return serverSelectionTimeoutMs;
    }

    /**
     * MongoDB 공식 Java Sync Driver용 {@link MongoClientSettings}를 생성합니다.
     */
    public MongoClientSettings toMongoClientSettings() {
        MongoClientSettings.Builder settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(uri))
                .applyToConnectionPoolSettings(pool -> pool
                        .maxSize(maxPoolSize)
                        .minSize(minPoolSize))
                .applyToSocketSettings(socket -> socket
                        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS))
                .applyToClusterSettings(cluster -> cluster
                        .serverSelectionTimeout(serverSelectionTimeoutMs, TimeUnit.MILLISECONDS));

        if (applicationName != null && !applicationName.isBlank()) {
            settings.applicationName(applicationName);
        }
        return settings.build();
    }

    private static String buildUri(
            String host,
            int port,
            String database,
            String username,
            String password,
            String authSource
    ) {
        String resolvedHost = (host == null || host.isBlank()) ? "localhost" : host.trim();
        var sb = new StringBuilder("mongodb://");
        if (username != null && !username.isBlank()) {
            sb.append(encode(username));
            if (password != null) {
                sb.append(':').append(encode(password));
            }
            sb.append('@');
        }
        sb.append(resolvedHost).append(':').append(port);
        if (database != null && !database.isBlank()) {
            sb.append('/').append(database.trim());
        }
        if (username != null && !username.isBlank() && authSource != null && !authSource.isBlank()) {
            sb.append("?authSource=").append(encode(authSource));
        }
        return sb.toString();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public static final class Builder {
        private String uri;
        private String host;
        private int port = DEFAULT_PORT;
        private String database;
        private String username;
        private String password;
        private String authSource = "admin";
        private String applicationName = "database-module";
        private int maxPoolSize = 20;
        private int minPoolSize = 0;
        private int connectTimeoutMs = 10_000;
        private int readTimeoutMs = 30_000;
        private int serverSelectionTimeoutMs = 10_000;

        private Builder() {
        }

        public Builder uri(String uri) {
            this.uri = uri;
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

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder password(String password) {
            this.password = password;
            return this;
        }

        public Builder authSource(String authSource) {
            this.authSource = authSource;
            return this;
        }

        public Builder applicationName(String applicationName) {
            this.applicationName = applicationName;
            return this;
        }

        public Builder maxPoolSize(int maxPoolSize) {
            if (maxPoolSize <= 0) {
                throw new IllegalArgumentException("maxPoolSize는 1 이상이어야 합니다.");
            }
            this.maxPoolSize = maxPoolSize;
            return this;
        }

        public Builder minPoolSize(int minPoolSize) {
            if (minPoolSize < 0) {
                throw new IllegalArgumentException("minPoolSize는 0 이상이어야 합니다.");
            }
            this.minPoolSize = minPoolSize;
            return this;
        }

        public Builder connectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
            return this;
        }

        public Builder readTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
            return this;
        }

        public Builder serverSelectionTimeoutMs(int serverSelectionTimeoutMs) {
            this.serverSelectionTimeoutMs = serverSelectionTimeoutMs;
            return this;
        }

        public MongoConfig build() {
            return new MongoConfig(this);
        }
    }
}
