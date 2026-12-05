package com.dbmodule;

import java.util.Locale;

/**
 * 지원하는 RDBMS 종류 및 JDBC 메타데이터 정의.
 */
public enum DatabaseType {

    MSSQL(
            "com.microsoft.sqlserver.jdbc.SQLServerDriver",
            1433,
            "SELECT 1",
            "mssql",
            "org.hibernate.dialect.SQLServerDialect"
    ),
    ORACLE(
            "oracle.jdbc.OracleDriver",
            1521,
            "SELECT 1 FROM DUAL",
            "oracle",
            "org.hibernate.dialect.OracleDialect"
    ),
    MYSQL(
            "com.mysql.cj.jdbc.Driver",
            3306,
            "SELECT 1",
            "mysql",
            "org.hibernate.dialect.MySQLDialect"
    ),
    MARIADB(
            "org.mariadb.jdbc.Driver",
            3306,
            "SELECT 1",
            "mariadb",
            "org.hibernate.dialect.MariaDBDialect"
    ),
    POSTGRESQL(
            "org.postgresql.Driver",
            5432,
            "SELECT 1",
            "postgresql",
            "org.hibernate.dialect.PostgreSQLDialect"
    ),
    SQLITE(
            "org.sqlite.JDBC",
            -1,
            "SELECT 1",
            "sqlite",
            "org.hibernate.community.dialect.SQLiteDialect"
    ),
    H2(
            "org.h2.Driver",
            -1,
            "SELECT 1",
            "h2",
            "org.hibernate.dialect.H2Dialect"
    );

    private final String driverClassName;
    private final int defaultPort;
    private final String validationQuery;
    private final String mybatisDatabaseId;
    private final String hibernateDialectClassName;

    DatabaseType(
            String driverClassName,
            int defaultPort,
            String validationQuery,
            String mybatisDatabaseId,
            String hibernateDialectClassName
    ) {
        this.driverClassName = driverClassName;
        this.defaultPort = defaultPort;
        this.validationQuery = validationQuery;
        this.mybatisDatabaseId = mybatisDatabaseId;
        this.hibernateDialectClassName = hibernateDialectClassName;
    }

    public String driverClassName() {
        return driverClassName;
    }

    public int defaultPort() {
        return defaultPort;
    }

    public String validationQuery() {
        return validationQuery;
    }

    /** MyBatis XML의 databaseId 속성에 사용할 표준 식별자 */
    public String mybatisDatabaseId() {
        return mybatisDatabaseId;
    }

    /** Hibernate ORM(7.x) 연동 시 사용할 공식 Dialect 클래스명 */
    public String hibernateDialectClassName() {
        return hibernateDialectClassName;
    }

    /**
     * JDBC URL 접두사에서 데이터베이스 종류를 자동 감지합니다.
     */
    public static DatabaseType detectFromUrl(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            throw new IllegalArgumentException("JDBC URL은 비어 있을 수 없습니다.");
        }
        String normalized = jdbcUrl.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("jdbc:sqlserver:")) {
            return MSSQL;
        }
        if (normalized.startsWith("jdbc:oracle:")) {
            return ORACLE;
        }
        if (normalized.startsWith("jdbc:mysql:")) {
            return MYSQL;
        }
        if (normalized.startsWith("jdbc:mariadb:")) {
            return MARIADB;
        }
        if (normalized.startsWith("jdbc:postgresql:") || normalized.startsWith("jdbc:pgsql:")) {
            return POSTGRESQL;
        }
        if (normalized.startsWith("jdbc:sqlite:")) {
            return SQLITE;
        }
        if (normalized.startsWith("jdbc:h2:")) {
            return H2;
        }
        throw new IllegalArgumentException("지원하지 않거나 인식할 수 없는 JDBC URL입니다: " + jdbcUrl);
    }

    /**
     * 호스트/포트/DB명으로부터 각 DB에 맞는 표준 JDBC URL을 생성합니다.
     *
     * @param host              서버 호스트 (SQLite/H2는 생략 가능)
     * @param port              포트 (0 이하이면 기본 포트 사용)
     * @param database          DB명 / Oracle 서비스명 또는 SID / SQLite 파일 경로 / H2 경로
     * @param oracleServiceName Oracle 접속 시 true면 서비스명(//host:port/service), false면 SID(host:port:sid)
     */
    public String buildJdbcUrl(String host, int port, String database, boolean oracleServiceName) {
        int resolvedPort = port > 0 ? port : defaultPort;
        return switch (this) {
            case MSSQL -> {
                requireHostAndDb(host, database);
                yield "jdbc:sqlserver://%s:%d;databaseName=%s;encrypt=true;trustServerCertificate=true"
                        .formatted(host, resolvedPort, database);
            }
            case ORACLE -> {
                requireHostAndDb(host, database);
                yield oracleServiceName
                        ? "jdbc:oracle:thin:@//%s:%d/%s".formatted(host, resolvedPort, database)
                        : "jdbc:oracle:thin:@%s:%d:%s".formatted(host, resolvedPort, database);
            }
            case MYSQL -> {
                requireHostAndDb(host, database);
                yield "jdbc:mysql://%s:%d/%s?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC&rewriteBatchedStatements=true"
                        .formatted(host, resolvedPort, database);
            }
            case MARIADB -> {
                requireHostAndDb(host, database);
                yield "jdbc:mariadb://%s:%d/%s".formatted(host, resolvedPort, database);
            }
            case POSTGRESQL -> {
                requireHostAndDb(host, database);
                yield "jdbc:postgresql://%s:%d/%s?reWriteBatchedInserts=true"
                        .formatted(host, resolvedPort, database);
            }
            case SQLITE -> {
                String path = (database == null || database.isBlank()) ? ":memory:" : database;
                yield "jdbc:sqlite:" + path;
            }
            case H2 -> {
                String path = (database == null || database.isBlank()) ? "mem:default;DB_CLOSE_DELAY=-1" : database;
                yield "jdbc:h2:" + path;
            }
        };
    }

    private void requireHostAndDb(String host, String database) {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException(name() + " 접속 시 host는 필수입니다.");
        }
        if (database == null || database.isBlank()) {
            throw new IllegalArgumentException(name() + " 접속 시 database(또는 서비스명/SID)는 필수입니다.");
        }
    }
}
