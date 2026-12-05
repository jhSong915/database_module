package com.dbmodule;

import com.dbmodule.dialect.DatabaseDialect;
import com.dbmodule.dialect.PaginationSql;
import com.dbmodule.mapping.ObjectMapper;
import com.dbmodule.mapping.ScalarConverter;
import com.dbmodule.sql.NamedParameterParser;
import com.dbmodule.sql.ParsedSql;
import com.dbmodule.sql.SqlSplitter;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * 단일 JDBC Connection(트랜잭션 컨텍스트) 위에서 모든 쿼리·CUD·배치·Bulk 기능을 실행하는 세션.
 * DatabaseService의 일반 메서드와 트랜잭션 블록 양쪽에서 동일한 실행 로직을 공유합니다.
 */
public final class TransactionSession {

    private final Connection connection;
    private final DatabaseDialect dialect;
    private final String jdbcUrl;
    private final int defaultTimeoutSeconds;
    private final int defaultBatchSize;
    private final BiConsumer<String, List<Object>> onExecuting;

    TransactionSession(
            Connection connection,
            DatabaseDialect dialect,
            String jdbcUrl,
            int defaultTimeoutSeconds,
            int defaultBatchSize,
            BiConsumer<String, List<Object>> onExecuting
    ) {
        this.connection = Objects.requireNonNull(connection, "connection은 null일 수 없습니다.");
        this.dialect = Objects.requireNonNull(dialect, "dialect는 null일 수 없습니다.");
        this.jdbcUrl = jdbcUrl;
        this.defaultTimeoutSeconds = defaultTimeoutSeconds;
        this.defaultBatchSize = defaultBatchSize;
        this.onExecuting = onExecuting;
    }

    /** 현재 트랜잭션의 원본 JDBC Connection 반환 */
    public Connection connection() {
        return connection;
    }

    /** 현재 세션의 DB 방언 반환 */
    public DatabaseDialect dialect() {
        return dialect;
    }

    // region === SELECT ===

    public List<Map<String, Object>> query(String sql, Object param) throws SQLException {
        return query(sql, param, defaultTimeoutSeconds);
    }

    public List<Map<String, Object>> query(String sql, Object param, int timeoutSeconds) throws SQLException {
        try (PreparedStatement pstmt = prepare(sql, param, List.of(), timeoutSeconds);
             ResultSet rs = pstmt.executeQuery()) {
            return extractRows(rs);
        }
    }

    public <T> List<T> queryForList(String sql, Class<T> targetType, Object param) throws SQLException {
        return queryForList(sql, targetType, param, defaultTimeoutSeconds);
    }

    public <T> List<T> queryForList(String sql, Class<T> targetType, Object param, int timeoutSeconds) throws SQLException {
        Objects.requireNonNull(targetType, "targetType은 null일 수 없습니다.");
        var list = new ArrayList<T>();
        try (PreparedStatement pstmt = prepare(sql, param, List.of(), timeoutSeconds);
             ResultSet rs = pstmt.executeQuery()) {
            while (rs.next()) {
                list.add(ObjectMapper.mapRow(rs, targetType));
            }
        }
        return list;
    }

    public <T> Optional<T> queryForObject(String sql, Class<T> targetType, Object param) throws SQLException {
        return queryForObject(sql, targetType, param, defaultTimeoutSeconds);
    }

    public <T> Optional<T> queryForObject(String sql, Class<T> targetType, Object param, int timeoutSeconds) throws SQLException {
        Objects.requireNonNull(targetType, "targetType은 null일 수 없습니다.");
        try (PreparedStatement pstmt = prepare(sql, param, List.of(), timeoutSeconds);
             ResultSet rs = pstmt.executeQuery()) {
            if (rs.next()) {
                return Optional.ofNullable(ObjectMapper.mapRow(rs, targetType));
            }
            return Optional.empty();
        }
    }

    public <T> List<T> queryMap(String sql, SqlFunction<ResultSet, T> mapper, Object param) throws SQLException {
        return queryMap(sql, mapper, param, defaultTimeoutSeconds);
    }

    public <T> List<T> queryMap(String sql, SqlFunction<ResultSet, T> mapper, Object param, int timeoutSeconds) throws SQLException {
        Objects.requireNonNull(mapper, "mapper는 null일 수 없습니다.");
        var list = new ArrayList<T>();
        try (PreparedStatement pstmt = prepare(sql, param, List.of(), timeoutSeconds);
             ResultSet rs = pstmt.executeQuery()) {
            while (rs.next()) {
                try {
                    list.add(mapper.apply(rs));
                } catch (SQLException e) {
                    throw e;
                } catch (Exception e) {
                    throw new SQLException("결과 매핑 중 오류가 발생했습니다.", e);
                }
            }
        }
        return list;
    }

    public List<Map<String, Object>> queryPage(String sql, Object param, long offset, int limit) throws SQLException {
        return queryPage(sql, param, offset, limit, defaultTimeoutSeconds);
    }

    public List<Map<String, Object>> queryPage(String sql, Object param, long offset, int limit, int timeoutSeconds) throws SQLException {
        PaginationSql paged = dialect.applyPagination(sql, offset, limit);
        try (PreparedStatement pstmt = prepare(paged.sql(), param, paged.trailingParams(), timeoutSeconds);
             ResultSet rs = pstmt.executeQuery()) {
            return extractRows(rs);
        }
    }

    public <T> List<T> queryPageForList(String sql, Class<T> targetType, Object param, long offset, int limit) throws SQLException {
        return queryPageForList(sql, targetType, param, offset, limit, defaultTimeoutSeconds);
    }

    public <T> List<T> queryPageForList(String sql, Class<T> targetType, Object param, long offset, int limit, int timeoutSeconds) throws SQLException {
        Objects.requireNonNull(targetType, "targetType은 null일 수 없습니다.");
        PaginationSql paged = dialect.applyPagination(sql, offset, limit);
        var list = new ArrayList<T>();
        try (PreparedStatement pstmt = prepare(paged.sql(), param, paged.trailingParams(), timeoutSeconds);
             ResultSet rs = pstmt.executeQuery()) {
            while (rs.next()) {
                list.add(ObjectMapper.mapRow(rs, targetType));
            }
        }
        return list;
    }

    /**
     * 세미콜론(;)으로 구분된 다중 SELECT 실행.
     * - MSSQL 또는 allowMultiQueries=true 설정 MySQL/MariaDB는 1회 통신으로 다중 ResultSet 수신
     * - Oracle, PostgreSQL, SQLite, H2 등 단일 Statement 다중 조회 미지원 DB는 동일 커넥션에서 안전하게 순차 실행
     */
    public Map<String, List<Map<String, Object>>> queryMultiple(
            String multiSql,
            String[] tableNames,
            Object param,
            int timeoutSeconds
    ) throws SQLException {
        if (dialect.supportsNativeMultiResultSet(jdbcUrl)) {
            return queryMultipleNative(multiSql, tableNames, param, timeoutSeconds);
        }

        List<String> statements = SqlSplitter.split(multiSql);
        var result = new LinkedHashMap<String, List<Map<String, Object>>>(statements.size() * 2);
        int tableIdx = 0;

        for (String stmtSql : statements) {
            try (PreparedStatement pstmt = prepare(stmtSql, param, List.of(), timeoutSeconds)) {
                boolean hasResultSet = pstmt.execute();
                while (hasResultSet) {
                    try (ResultSet rs = pstmt.getResultSet()) {
                        result.put(resolveTableName(tableNames, tableIdx), extractRows(rs));
                        tableIdx++;
                    }
                    hasResultSet = pstmt.getMoreResults();
                }
            }
        }
        return result;
    }

    private Map<String, List<Map<String, Object>>> queryMultipleNative(
            String multiSql,
            String[] tableNames,
            Object param,
            int timeoutSeconds
    ) throws SQLException {
        var result = new LinkedHashMap<String, List<Map<String, Object>>>();
        try (PreparedStatement pstmt = prepare(multiSql, param, List.of(), timeoutSeconds)) {
            boolean hasResultSet = pstmt.execute();
            int tableIdx = 0;

            while (hasResultSet || pstmt.getUpdateCount() != -1) {
                if (hasResultSet) {
                    try (ResultSet rs = pstmt.getResultSet()) {
                        result.put(resolveTableName(tableNames, tableIdx), extractRows(rs));
                        tableIdx++;
                    }
                }
                hasResultSet = pstmt.getMoreResults();
            }
        }
        return result;
    }

    public <T> T scalar(String sql, Class<T> clazz, Object param) throws SQLException {
        return scalar(sql, clazz, param, defaultTimeoutSeconds);
    }

    public <T> T scalar(String sql, Class<T> clazz, Object param, int timeoutSeconds) throws SQLException {
        Objects.requireNonNull(clazz, "clazz는 null일 수 없습니다.");
        try (PreparedStatement pstmt = prepare(sql, param, List.of(), timeoutSeconds);
             ResultSet rs = pstmt.executeQuery()) {
            if (rs.next()) {
                return ScalarConverter.convert(rs.getObject(1), clazz);
            }
            return null;
        }
    }

    // endregion

    // region === CUD & BATCH ===

    public int execute(String sql, Object param) throws SQLException {
        return execute(sql, param, defaultTimeoutSeconds);
    }

    public int execute(String sql, Object param, int timeoutSeconds) throws SQLException {
        try (PreparedStatement pstmt = prepare(sql, param, List.of(), timeoutSeconds)) {
            return pstmt.executeUpdate();
        }
    }

    public <T> T executeAndReturnKey(String sql, Class<T> keyType, Object param) throws SQLException {
        return executeAndReturnKey(sql, null, keyType, param, defaultTimeoutSeconds);
    }

    /**
     * INSERT 실행 후 자동 생성 키(PK)를 반환합니다.
     * Oracle의 경우 keyColumnName(예: "ID")을 명시하면 ROWID 대신 실제 키 컬럼 값을 반환합니다.
     */
    public <T> T executeAndReturnKey(
            String sql,
            String keyColumnName,
            Class<T> keyType,
            Object param,
            int timeoutSeconds
    ) throws SQLException {
        Objects.requireNonNull(keyType, "keyType은 null일 수 없습니다.");
        ParsedSql parsed = NamedParameterParser.parse(sql);
        PreparedStatement pstmt = (keyColumnName != null && !keyColumnName.isBlank())
                ? connection.prepareStatement(parsed.executableSql(), new String[]{keyColumnName})
                : connection.prepareStatement(parsed.executableSql(), Statement.RETURN_GENERATED_KEYS);

        try (pstmt) {
            bindNamedAndTrailing(pstmt, sql, parsed, param, List.of(), timeoutSeconds);
            pstmt.executeUpdate();
            try (ResultSet keys = pstmt.getGeneratedKeys()) {
                if (keys.next()) {
                    return ScalarConverter.convert(keys.getObject(1), keyType);
                }
                return null;
            }
        }
    }

    public int[] executeBatch(String sql, List<?> params) throws SQLException {
        return executeBatch(sql, params, defaultBatchSize, defaultTimeoutSeconds);
    }

    public int[] executeBatch(String sql, List<?> params, int batchSize, int timeoutSeconds) throws SQLException {
        if (params == null || params.isEmpty()) {
            return new int[0];
        }
        ParsedSql parsed = NamedParameterParser.parse(sql);
        int effectiveBatch = batchSize > 0 ? batchSize : defaultBatchSize;
        var results = new ArrayList<Integer>(params.size());

        try (PreparedStatement pstmt = connection.prepareStatement(parsed.executableSql())) {
            if (timeoutSeconds > 0) {
                pstmt.setQueryTimeout(timeoutSeconds);
            }
            int count = 0;
            for (Object item : params) {
                var boundValues = bindNamedParameters(pstmt, parsed, item);
                if (onExecuting != null) {
                    onExecuting.accept(sql, boundValues);
                }
                pstmt.addBatch();
                if (++count % effectiveBatch == 0) {
                    for (int r : pstmt.executeBatch()) {
                        results.add(r);
                    }
                }
            }
            if (count % effectiveBatch != 0) {
                for (int r : pstmt.executeBatch()) {
                    results.add(r);
                }
            }
        }

        int[] arr = new int[results.size()];
        for (int i = 0; i < results.size(); i++) {
            arr[i] = results.get(i);
        }
        return arr;
    }

    // endregion

    // region === BULK ===

    public void bulkInsert(String destinationTable, ResultSet sourceRs, int batchSize, int timeoutSeconds) throws SQLException {
        dialect.bulkInsert(connection, destinationTable, sourceRs, batchSize > 0 ? batchSize : defaultBatchSize, timeoutSeconds);
    }

    public void bulkInsert(String destinationTable, List<?> items) throws SQLException {
        bulkInsert(destinationTable, items, defaultBatchSize, defaultTimeoutSeconds);
    }

    public void bulkInsert(String destinationTable, List<?> items, int batchSize, int timeoutSeconds) throws SQLException {
        ObjectMapper.TableData data = ObjectMapper.extractTableData(items);
        if (data.rows().isEmpty()) {
            return;
        }
        dialect.bulkInsertRows(connection, destinationTable, data.columns(), data.rows(),
                batchSize > 0 ? batchSize : defaultBatchSize, timeoutSeconds);
    }

    public void bulkMerge(
            String targetTable,
            ResultSet sourceRs,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        dialect.bulkMerge(connection, targetTable, sourceRs, keyColumns, updateColumns, insertColumns,
                batchSize > 0 ? batchSize : defaultBatchSize, timeoutSeconds);
    }

    public void bulkMerge(
            String targetTable,
            List<?> items,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns
    ) throws SQLException {
        bulkMerge(targetTable, items, keyColumns, updateColumns, insertColumns, defaultBatchSize, defaultTimeoutSeconds);
    }

    public void bulkMerge(
            String targetTable,
            List<?> items,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        ObjectMapper.TableData data = ObjectMapper.extractTableData(items);
        if (data.rows().isEmpty()) {
            return;
        }
        dialect.bulkMergeRows(connection, targetTable, data.columns(), data.rows(),
                keyColumns, updateColumns, insertColumns,
                batchSize > 0 ? batchSize : defaultBatchSize, timeoutSeconds);
    }

    // endregion

    // region === INTERNAL ===

    private PreparedStatement prepare(String sql, Object param, List<Object> trailingParams, int timeoutSeconds) throws SQLException {
        ParsedSql parsed = NamedParameterParser.parse(sql);
        PreparedStatement pstmt = connection.prepareStatement(parsed.executableSql());
        try {
            bindNamedAndTrailing(pstmt, sql, parsed, param, trailingParams, timeoutSeconds);
            return pstmt;
        } catch (SQLException | RuntimeException e) {
            pstmt.close();
            throw e;
        }
    }

    private void bindNamedAndTrailing(
            PreparedStatement pstmt,
            String originalSql,
            ParsedSql parsed,
            Object param,
            List<Object> trailingParams,
            int timeoutSeconds
    ) throws SQLException {
        if (timeoutSeconds > 0) {
            pstmt.setQueryTimeout(timeoutSeconds);
        }
        List<Object> orderedValues = bindNamedParameters(pstmt, parsed, param);
        int idx = parsed.paramNames().size() + 1;
        for (Object extra : trailingParams) {
            setParameter(pstmt, idx++, extra);
            orderedValues.add(extra);
        }
        if (onExecuting != null) {
            onExecuting.accept(originalSql, orderedValues);
        }
    }

    private List<Object> bindNamedParameters(PreparedStatement pstmt, ParsedSql parsed, Object param) throws SQLException {
        var orderedValues = new ArrayList<Object>(parsed.paramNames().size());
        if (!parsed.paramNames().isEmpty()) {
            Map<String, Object> paramMap = ObjectMapper.toParameterMap(param);
            int idx = 1;
            for (String name : parsed.paramNames()) {
                Object val = paramMap.get(name);
                setParameter(pstmt, idx++, val);
                orderedValues.add(val);
            }
        }
        return orderedValues;
    }

    private void setParameter(PreparedStatement pstmt, int index, Object value) throws SQLException {
        switch (value) {
            case null -> pstmt.setObject(index, null);
            case Enum<?> e -> pstmt.setString(index, e.name());
            case UUID u -> {
                if (dialect.type() == DatabaseType.POSTGRESQL) {
                    pstmt.setObject(index, u);
                } else {
                    pstmt.setString(index, u.toString());
                }
            }
            case LocalDate ld -> {
                if (dialect.type() == DatabaseType.SQLITE) {
                    pstmt.setString(index, ld.toString());
                } else {
                    pstmt.setObject(index, ld);
                }
            }
            case LocalDateTime ldt -> {
                if (dialect.type() == DatabaseType.SQLITE) {
                    pstmt.setString(index, ldt.toString());
                } else {
                    pstmt.setObject(index, ldt);
                }
            }
            case LocalTime lt -> {
                if (dialect.type() == DatabaseType.SQLITE) {
                    pstmt.setString(index, lt.toString());
                } else {
                    pstmt.setObject(index, lt);
                }
            }
            default -> pstmt.setObject(index, value);
        }
    }

    private static List<Map<String, Object>> extractRows(ResultSet rs) throws SQLException {
        var list = new ArrayList<Map<String, Object>>();
        while (rs.next()) {
            list.add(ObjectMapper.extractRowMap(rs));
        }
        return list;
    }

    private static String resolveTableName(String[] tableNames, int tableIdx) {
        if (tableNames != null && tableIdx < tableNames.length && tableNames[tableIdx] != null) {
            return tableNames[tableIdx];
        }
        return "Table" + (tableIdx == 0 ? "" : String.valueOf(tableIdx));
    }

    // endregion
}
