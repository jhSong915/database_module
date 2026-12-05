package com.dbmodule.dialect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 표준 JDBC 배치 기반 대량 삽입·병합 공통 로직을 제공하는 추상 방언 클래스.
 */
public abstract sealed class AbstractJdbcDialect implements DatabaseDialect
        permits MssqlDialect, OracleDialect, MySqlDialect, MariaDbDialect, PostgreSqlDialect, SqliteDialect, H2Dialect {

    protected static final int DEFAULT_BATCH_SIZE = 1000;

    @Override
    public void bulkInsert(
            Connection conn,
            String destinationTable,
            ResultSet sourceRs,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        List<String> columns = extractColumnNames(sourceRs);
        String sql = buildInsertSql(destinationTable, columns);
        int effectiveBatch = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;

        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            if (timeoutSeconds > 0) {
                pstmt.setQueryTimeout(timeoutSeconds);
            }
            int count = 0;
            while (sourceRs.next()) {
                for (int i = 1; i <= columns.size(); i++) {
                    pstmt.setObject(i, sourceRs.getObject(i));
                }
                pstmt.addBatch();
                if (++count % effectiveBatch == 0) {
                    pstmt.executeBatch();
                }
            }
            if (count % effectiveBatch != 0) {
                pstmt.executeBatch();
            }
        }
    }

    @Override
    public void bulkInsertRows(
            Connection conn,
            String destinationTable,
            List<String> columns,
            List<List<Object>> rows,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException("bulkInsert 대상 컬럼은 최소 1개 이상이어야 합니다.");
        }
        if (rows == null || rows.isEmpty()) {
            return;
        }

        String sql = buildInsertSql(destinationTable, columns);
        int effectiveBatch = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;

        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            if (timeoutSeconds > 0) {
                pstmt.setQueryTimeout(timeoutSeconds);
            }
            int count = 0;
            for (List<Object> row : rows) {
                for (int i = 0; i < columns.size(); i++) {
                    Object val = i < row.size() ? row.get(i) : null;
                    pstmt.setObject(i + 1, val);
                }
                pstmt.addBatch();
                if (++count % effectiveBatch == 0) {
                    pstmt.executeBatch();
                }
            }
            if (count % effectiveBatch != 0) {
                pstmt.executeBatch();
            }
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
        List<String> sourceColumns = extractColumnNames(sourceRs);
        MergePlan plan = buildMergePlan(targetTable, sourceColumns, keyColumns, updateColumns, insertColumns);
        int[] columnIndices = resolveColumnIndices(sourceColumns, plan.bindColumns());
        int effectiveBatch = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;

        try (PreparedStatement pstmt = conn.prepareStatement(plan.sql())) {
            if (timeoutSeconds > 0) {
                pstmt.setQueryTimeout(timeoutSeconds);
            }
            int count = 0;
            while (sourceRs.next()) {
                for (int i = 0; i < columnIndices.length; i++) {
                    pstmt.setObject(i + 1, sourceRs.getObject(columnIndices[i] + 1));
                }
                pstmt.addBatch();
                if (++count % effectiveBatch == 0) {
                    pstmt.executeBatch();
                }
            }
            if (count % effectiveBatch != 0) {
                pstmt.executeBatch();
            }
        }
    }

    @Override
    public void bulkMergeRows(
            Connection conn,
            String targetTable,
            List<String> columns,
            List<List<Object>> rows,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        validateKeyColumns(keyColumns);
        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException("bulkMerge 대상 컬럼은 최소 1개 이상이어야 합니다.");
        }
        if (rows == null || rows.isEmpty()) {
            return;
        }

        MergePlan plan = buildMergePlan(targetTable, columns, keyColumns, updateColumns, insertColumns);
        int[] columnIndices = resolveColumnIndices(columns, plan.bindColumns());
        int effectiveBatch = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;

        try (PreparedStatement pstmt = conn.prepareStatement(plan.sql())) {
            if (timeoutSeconds > 0) {
                pstmt.setQueryTimeout(timeoutSeconds);
            }
            int count = 0;
            for (List<Object> row : rows) {
                for (int i = 0; i < columnIndices.length; i++) {
                    int srcIdx = columnIndices[i];
                    Object val = srcIdx < row.size() ? row.get(srcIdx) : null;
                    pstmt.setObject(i + 1, val);
                }
                pstmt.addBatch();
                if (++count % effectiveBatch == 0) {
                    pstmt.executeBatch();
                }
            }
            if (count % effectiveBatch != 0) {
                pstmt.executeBatch();
            }
        }
    }

    protected String buildInsertSql(String destinationTable, List<String> columns) {
        String formattedTable = formatTableName(destinationTable);
        String colList = columns.stream().map(this::escapeIdentifier).collect(Collectors.joining(", "));
        String placeholders = String.join(", ", Collections.nCopies(columns.size(), "?"));
        return "INSERT INTO %s (%s) VALUES (%s)".formatted(formattedTable, colList, placeholders);
    }

    protected static List<String> extractColumnNames(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int colCount = meta.getColumnCount();
        var columns = new ArrayList<String>(colCount);
        for (int i = 1; i <= colCount; i++) {
            String label = meta.getColumnLabel(i);
            columns.add((label != null && !label.isBlank()) ? label : meta.getColumnName(i));
        }
        return columns;
    }

    protected static void validateKeyColumns(String[] keyColumns) {
        if (keyColumns == null || keyColumns.length == 0) {
            throw new IllegalArgumentException("bulkMerge 시 keyColumns는 최소 1개 이상 지정해야 합니다.");
        }
    }

    /**
     * MERGE 문에서 참조할 모든 유니크 컬럼 목록을 순서대로 수집합니다.
     */
    protected static List<String> collectDistinctColumns(
            List<String> sourceColumns,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns
    ) {
        var ordered = new LinkedHashSet<String>();
        if (sourceColumns != null && !sourceColumns.isEmpty()) {
            ordered.addAll(sourceColumns);
            return List.copyOf(ordered);
        }
        if (keyColumns != null) {
            Collections.addAll(ordered, keyColumns);
        }
        if (updateColumns != null) {
            Collections.addAll(ordered, updateColumns);
        }
        if (insertColumns != null) {
            Collections.addAll(ordered, insertColumns);
        }
        return List.copyOf(ordered);
    }

    /**
     * INSERT 기반 UPSERT(MySQL/MariaDB/PostgreSQL/SQLite)에서 INSERT할 컬럼 목록을 결정합니다.
     */
    protected static List<String> resolveUpsertInsertColumns(
            List<String> sourceColumns,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns
    ) {
        if (insertColumns != null && insertColumns.length > 0) {
            var set = new LinkedHashSet<String>();
            Collections.addAll(set, insertColumns);
            if (keyColumns != null) {
                Collections.addAll(set, keyColumns);
            }
            if (updateColumns != null) {
                Collections.addAll(set, updateColumns);
            }
            return List.copyOf(set);
        }
        return collectDistinctColumns(sourceColumns, keyColumns, updateColumns, insertColumns);
    }

    protected static int[] resolveColumnIndices(List<String> sourceColumns, List<String> bindColumns) {
        Map<String, Integer> lookup = new LinkedHashMap<>();
        for (int i = 0; i < sourceColumns.size(); i++) {
            lookup.putIfAbsent(sourceColumns.get(i).toLowerCase(Locale.ROOT), i);
        }
        int[] indices = new int[bindColumns.size()];
        for (int i = 0; i < bindColumns.size(); i++) {
            Integer idx = lookup.get(bindColumns.get(i).toLowerCase(Locale.ROOT));
            if (idx == null) {
                throw new IllegalArgumentException(
                        "소스 데이터에서 컬럼 '%s'을(를) 찾을 수 없습니다. 사용 가능 컬럼: %s"
                                .formatted(bindColumns.get(i), sourceColumns)
                );
            }
            indices[i] = idx;
        }
        return indices;
    }

    protected static String stripTrailingSemicolon(String sql) {
        if (sql == null) {
            return "";
        }
        String trimmed = sql.trim();
        while (trimmed.endsWith(";")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    private static final java.util.regex.Pattern SIMPLE_IDENTIFIER =
            java.util.regex.Pattern.compile("^[A-Za-z_][A-Za-z0-9_$]*$");

    private static final java.util.Set<String> STRICT_RESERVED_WORDS = java.util.Set.of(
            "SELECT", "FROM", "WHERE", "ORDER", "GROUP", "TABLE", "INDEX", "INSERT", "UPDATE",
            "DELETE", "VALUES", "CREATE", "DROP", "ALTER", "JOIN", "ON", "AS", "AND", "OR",
            "NOT", "NULL", "PRIMARY", "FOREIGN", "REFERENCES", "CHECK", "DEFAULT", "DISTINCT",
            "UNION", "ALL", "CASE", "WHEN", "THEN", "ELSE", "END", "IN", "IS", "LIKE",
            "BETWEEN", "EXISTS", "HAVING", "LIMIT", "OFFSET", "FETCH", "USER", "GRANT", "REVOKE"
    );

    protected static String quoteDouble(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("식별자는 비어 있을 수 없습니다.");
        }
        String trimmed = name.trim();
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        return "\"" + trimmed.replace("\"", "\"\"") + "\"";
    }

    /**
     * Oracle/PostgreSQL/H2처럼 큰따옴표 사용 시 대소문자를 엄격히 구분하는 DB를 위한 안전한 식별자 처리.
     * - 이미 큰따옴표로 감싸져 있으면 그대로 이스케이프 유지
     * - 일반 식별자(영문/숫자/언더스코어)이고 핵심 예약어가 아니면 따옴표 없이 반환하여 DB 기본 폴딩 규칙과 호환
     * - 공백·특수문자·핵심 예약어가 포함된 경우 큰따옴표로 안전하게 이스케이프
     */
    protected static String quoteDoubleSmart(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("식별자는 비어 있을 수 없습니다.");
        }
        String trimmed = name.trim();
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            String inner = trimmed.substring(1, trimmed.length() - 1);
            return "\"" + inner.replace("\"", "\"\"") + "\"";
        }
        if (SIMPLE_IDENTIFIER.matcher(trimmed).matches()
                && !STRICT_RESERVED_WORDS.contains(trimmed.toUpperCase(Locale.ROOT))) {
            return trimmed;
        }
        return "\"" + trimmed.replace("\"", "\"\"") + "\"";
    }

    protected static String quoteBacktick(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("식별자는 비어 있을 수 없습니다.");
        }
        String trimmed = name.trim();
        if (trimmed.startsWith("`") && trimmed.endsWith("`") && trimmed.length() >= 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        return "`" + trimmed.replace("`", "``") + "`";
    }
}
