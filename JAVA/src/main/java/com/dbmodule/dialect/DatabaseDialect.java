package com.dbmodule.dialect;

import com.dbmodule.DatabaseType;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * RDBMS별 SQL 방언(식별자 이스케이프, 페이징, 대량 삽입/병합)을 추상화하는 Sealed 인터페이스.
 */
public sealed interface DatabaseDialect permits AbstractJdbcDialect {

    DatabaseType type();

    /**
     * 테이블/컬럼 식별자를 해당 DB 문법에 맞게 이스케이프합니다.
     */
    String escapeIdentifier(String name);

    /**
     * 스키마가 포함된 테이블명(예: dbo.Users, HR.EMPLOYEES)을 세그먼트별로 이스케이프합니다.
     */
    default String formatTableName(String rawTableName) {
        if (rawTableName == null || rawTableName.isBlank()) {
            throw new IllegalArgumentException("테이블 이름은 비어 있을 수 없습니다.");
        }
        return String.join(".", Arrays.stream(rawTableName.split("\\."))
                .map(this::escapeIdentifier)
                .toList());
    }

    /**
     * 원본 SELECT SQL에 DB별 페이징 절을 적용합니다.
     */
    PaginationSql applyPagination(String sql, long offset, int limit);

    /**
     * 단일 Statement에서 세미콜론(;) 다중 ResultSet을 네이티브로 지원하는지 여부.
     */
    default boolean supportsNativeMultiResultSet(String jdbcUrl) {
        return false;
    }

    /**
     * 방언별 대량 MERGE/UPSERT SQL과 바인딩 컬럼 순서를 생성합니다.
     */
    MergePlan buildMergePlan(
            String targetTable,
            List<String> sourceColumns,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns
    );

    /**
     * ResultSet 소스를 대상으로 대량 삽입을 수행합니다.
     */
    void bulkInsert(
            Connection conn,
            String destinationTable,
            ResultSet sourceRs,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException;

    /**
     * 컬럼/행 리스트를 대상으로 대량 삽입을 수행합니다.
     */
    void bulkInsertRows(
            Connection conn,
            String destinationTable,
            List<String> columns,
            List<List<Object>> rows,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException;

    /**
     * ResultSet 소스를 대상으로 대량 병합(Upsert)을 수행합니다.
     */
    void bulkMerge(
            Connection conn,
            String targetTable,
            ResultSet sourceRs,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException;

    /**
     * 컬럼/행 리스트를 대상으로 대량 병합(Upsert)을 수행합니다.
     */
    void bulkMergeRows(
            Connection conn,
            String targetTable,
            List<String> columns,
            List<List<Object>> rows,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException;

    /**
     * DatabaseType에 해당하는 방언 구현체를 반환합니다.
     */
    static DatabaseDialect of(DatabaseType type) {
        Objects.requireNonNull(type, "DatabaseType은 null일 수 없습니다.");
        return switch (type) {
            case MSSQL -> MssqlDialect.INSTANCE;
            case ORACLE -> OracleDialect.INSTANCE;
            case MYSQL -> MySqlDialect.INSTANCE;
            case MARIADB -> MariaDbDialect.INSTANCE;
            case POSTGRESQL -> PostgreSqlDialect.INSTANCE;
            case SQLITE -> SqliteDialect.INSTANCE;
            case H2 -> H2Dialect.INSTANCE;
        };
    }
}
