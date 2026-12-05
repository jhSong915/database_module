package com.dbmodule.dialect;

import com.dbmodule.DatabaseType;
import com.microsoft.sqlserver.jdbc.ISQLServerConnection;
import com.microsoft.sqlserver.jdbc.SQLServerBulkCopy;
import com.microsoft.sqlserver.jdbc.SQLServerBulkCopyOptions;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Microsoft SQL Server(MSSQL) 구현체.
 * - 대괄호 식별자 이스케이프([table])
 * - OFFSET ... ROWS FETCH NEXT ... ROWS ONLY 페이징
 * - SQLServerBulkCopy 네이티브 고속 대량 삽입 및 #TempBulk + MERGE 대량 병합
 */
public final class MssqlDialect extends AbstractJdbcDialect {

    public static final MssqlDialect INSTANCE = new MssqlDialect();

    private MssqlDialect() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.MSSQL;
    }

    @Override
    public String escapeIdentifier(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("식별자는 비어 있을 수 없습니다.");
        }
        String trimmed = name.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length() >= 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        return "[" + trimmed.replace("]", "]]") + "]";
    }

    @Override
    public PaginationSql applyPagination(String sql, long offset, int limit) {
        String base = stripTrailingSemicolon(sql);
        return new PaginationSql(base + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", List.of(offset, limit));
    }

    @Override
    public boolean supportsNativeMultiResultSet(String jdbcUrl) {
        return true;
    }

    @Override
    public MergePlan buildMergePlan(
            String targetTable,
            List<String> sourceColumns,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns
    ) {
        validateKeyColumns(keyColumns);
        List<String> bindCols = collectDistinctColumns(sourceColumns, keyColumns, updateColumns, insertColumns);
        String formattedTarget = formatTableName(targetTable);

        String placeholders = String.join(", ", Collections.nCopies(bindCols.size(), "?"));
        String srcColAliases = bindCols.stream().map(this::escapeIdentifier).collect(Collectors.joining(", "));
        String onClause = Arrays.stream(keyColumns)
                .map(k -> "T." + escapeIdentifier(k) + " = S." + escapeIdentifier(k))
                .collect(Collectors.joining(" AND "));

        var sql = new StringBuilder();
        sql.append("MERGE INTO ").append(formattedTarget).append(" AS T ")
                .append("USING (VALUES (").append(placeholders).append(")) AS S (").append(srcColAliases).append(") ")
                .append("ON (").append(onClause).append(")");

        boolean hasUpdate = updateColumns != null && updateColumns.length > 0;
        boolean hasInsert = insertColumns != null && insertColumns.length > 0;
        if (!hasUpdate && !hasInsert) {
            throw new IllegalArgumentException("updateColumns 또는 insertColumns 중 하나는 반드시 지정해야 합니다.");
        }

        if (hasUpdate) {
            String updateClause = Arrays.stream(updateColumns)
                    .map(c -> "T." + escapeIdentifier(c) + " = S." + escapeIdentifier(c))
                    .collect(Collectors.joining(", "));
            sql.append(" WHEN MATCHED THEN UPDATE SET ").append(updateClause);
        }

        if (hasInsert) {
            String insCols = Arrays.stream(insertColumns).map(this::escapeIdentifier).collect(Collectors.joining(", "));
            String srcCols = Arrays.stream(insertColumns).map(c -> "S." + escapeIdentifier(c)).collect(Collectors.joining(", "));
            sql.append(" WHEN NOT MATCHED BY TARGET THEN INSERT (").append(insCols).append(") VALUES (").append(srcCols).append(")");
        }
        sql.append(";");

        return new MergePlan(sql.toString(), bindCols);
    }

    @Override
    public void bulkInsert(
            Connection conn,
            String destinationTable,
            ResultSet sourceRs,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        Connection nativeConn = unwrapMssqlConnection(conn);
        try (var bulkCopy = new SQLServerBulkCopy(nativeConn)) {
            var options = new SQLServerBulkCopyOptions();
            options.setTableLock(true);
            options.setCheckConstraints(true);
            options.setKeepIdentity(true);
            if (batchSize > 0) {
                options.setBatchSize(batchSize);
            }
            if (timeoutSeconds > 0) {
                options.setBulkCopyTimeout(timeoutSeconds);
            }
            bulkCopy.setBulkCopyOptions(options);
            bulkCopy.setDestinationTableName(formatTableName(destinationTable));
            bulkCopy.writeToServer(sourceRs);
        }
    }

    @Override
    public void bulkMerge(
            Connection conn,
            String targetTable,
            ResultSet sourceRs,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        validateKeyColumns(keyColumns);
        boolean hasUpdate = updateColumns != null && updateColumns.length > 0;
        boolean hasInsert = insertColumns != null && insertColumns.length > 0;
        if (!hasUpdate && !hasInsert) {
            throw new IllegalArgumentException("updateColumns 또는 insertColumns 중 하나는 반드시 지정해야 합니다.");
        }

        String formattedTarget = formatTableName(targetTable);
        String tempTableName = "#TempBulk_" + UUID.randomUUID().toString().replace("-", "");
        Connection nativeConn = unwrapMssqlConnection(conn);

        try {
            // 1. 임시 테이블 생성
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("SELECT TOP 0 * INTO " + tempTableName + " FROM " + formattedTarget + ";");
            }

            // 2. 임시 테이블로 네이티브 BulkCopy
            try (var bulkCopy = new SQLServerBulkCopy(nativeConn)) {
                var options = new SQLServerBulkCopyOptions();
                options.setKeepIdentity(true);
                if (batchSize > 0) {
                    options.setBatchSize(batchSize);
                }
                if (timeoutSeconds > 0) {
                    options.setBulkCopyTimeout(timeoutSeconds);
                }
                bulkCopy.setBulkCopyOptions(options);
                bulkCopy.setDestinationTableName(tempTableName);
                bulkCopy.writeToServer(sourceRs);
            }

            // 3. 조인 키 클러스터드 인덱스 생성
            String escapedKeys = Arrays.stream(keyColumns).map(this::escapeIdentifier).collect(Collectors.joining(", "));
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE CLUSTERED INDEX IX_Temp_Keys ON " + tempTableName + " (" + escapedKeys + ");");
            }

            // 4. MERGE 문 조립 및 실행
            String onClause = Arrays.stream(keyColumns)
                    .map(k -> "T." + escapeIdentifier(k) + " = S." + escapeIdentifier(k))
                    .collect(Collectors.joining(" AND "));

            var mergeSql = new StringBuilder()
                    .append("MERGE INTO ").append(formattedTarget).append(" AS T ")
                    .append("USING ").append(tempTableName).append(" AS S ")
                    .append("ON (").append(onClause).append(")");

            if (hasUpdate) {
                String updateClause = Arrays.stream(updateColumns)
                        .map(c -> "T." + escapeIdentifier(c) + " = S." + escapeIdentifier(c))
                        .collect(Collectors.joining(", "));
                mergeSql.append(" WHEN MATCHED THEN UPDATE SET ").append(updateClause);
            }
            if (hasInsert) {
                String insCols = Arrays.stream(insertColumns).map(this::escapeIdentifier).collect(Collectors.joining(", "));
                String srcCols = Arrays.stream(insertColumns).map(c -> "S." + escapeIdentifier(c)).collect(Collectors.joining(", "));
                mergeSql.append(" WHEN NOT MATCHED BY TARGET THEN INSERT (").append(insCols).append(") VALUES (").append(srcCols).append(")");
            }
            mergeSql.append(";");

            try (Statement stmt = conn.createStatement()) {
                if (timeoutSeconds > 0) {
                    stmt.setQueryTimeout(timeoutSeconds);
                }
                stmt.execute(mergeSql.toString());
            }
        } finally {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("IF OBJECT_ID('tempdb.." + tempTableName + "') IS NOT NULL DROP TABLE " + tempTableName + ";");
            } catch (SQLException ignored) {
                // 세션 종료 시 자동 제거되므로 정리 실패 무시
            }
        }
    }

    private static Connection unwrapMssqlConnection(Connection conn) throws SQLException {
        if (conn.isWrapperFor(ISQLServerConnection.class)) {
            return conn.unwrap(ISQLServerConnection.class);
        }
        return conn;
    }
}
