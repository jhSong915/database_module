package com.dbmodule.dialect;

import com.dbmodule.DatabaseType;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * MariaDB 방언 구현체.
 * - 백틱 식별자 이스케이프(`table`)
 * - LIMIT ? OFFSET ? 페이징
 * - INSERT INTO ... VALUES (...) ON DUPLICATE KEY UPDATE col = VALUES(col) 기반 대량 Upsert
 */
public final class MariaDbDialect extends AbstractJdbcDialect {

    public static final MariaDbDialect INSTANCE = new MariaDbDialect();

    private MariaDbDialect() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.MARIADB;
    }

    @Override
    public String escapeIdentifier(String name) {
        return quoteBacktick(name);
    }

    @Override
    public PaginationSql applyPagination(String sql, long offset, int limit) {
        String base = stripTrailingSemicolon(sql);
        return new PaginationSql(base + " LIMIT ? OFFSET ?", List.of(limit, offset));
    }

    @Override
    public boolean supportsNativeMultiResultSet(String jdbcUrl) {
        return jdbcUrl != null && jdbcUrl.toLowerCase(Locale.ROOT).contains("allowmultiqueries=true");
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
        List<String> bindCols = resolveUpsertInsertColumns(sourceColumns, keyColumns, updateColumns, insertColumns);
        String formattedTarget = formatTableName(targetTable);
        String colList = bindCols.stream().map(this::escapeIdentifier).collect(Collectors.joining(", "));
        String placeholders = String.join(", ", Collections.nCopies(bindCols.size(), "?"));

        if (updateColumns == null || updateColumns.length == 0) {
            String sql = "INSERT IGNORE INTO %s (%s) VALUES (%s)".formatted(formattedTarget, colList, placeholders);
            return new MergePlan(sql, bindCols);
        }

        String updateClause = Arrays.stream(updateColumns)
                .map(c -> escapeIdentifier(c) + " = VALUES(" + escapeIdentifier(c) + ")")
                .collect(Collectors.joining(", "));
        String sql = "INSERT INTO %s (%s) VALUES (%s) ON DUPLICATE KEY UPDATE %s"
                .formatted(formattedTarget, colList, placeholders, updateClause);
        return new MergePlan(sql, bindCols);
    }
}
