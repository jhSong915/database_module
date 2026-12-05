package com.dbmodule.dialect;

import com.dbmodule.DatabaseType;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * PostgreSQL 구현체.
 * - 큰따옴표 식별자 이스케이프("table")
 * - LIMIT ? OFFSET ? 페이징
 * - INSERT INTO ... ON CONFLICT (...) DO UPDATE SET ... 기반 대량 Upsert
 */
public final class PostgreSqlDialect extends AbstractJdbcDialect {

    public static final PostgreSqlDialect INSTANCE = new PostgreSqlDialect();

    private PostgreSqlDialect() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.POSTGRESQL;
    }

    @Override
    public String escapeIdentifier(String name) {
        return quoteDoubleSmart(name);
    }

    @Override
    public PaginationSql applyPagination(String sql, long offset, int limit) {
        String base = stripTrailingSemicolon(sql);
        return new PaginationSql(base + " LIMIT ? OFFSET ?", List.of(limit, offset));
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
        String conflictKeys = Arrays.stream(keyColumns).map(this::escapeIdentifier).collect(Collectors.joining(", "));

        if (updateColumns == null || updateColumns.length == 0) {
            String sql = "INSERT INTO %s (%s) VALUES (%s) ON CONFLICT (%s) DO NOTHING"
                    .formatted(formattedTarget, colList, placeholders, conflictKeys);
            return new MergePlan(sql, bindCols);
        }

        String updateClause = Arrays.stream(updateColumns)
                .map(c -> escapeIdentifier(c) + " = EXCLUDED." + escapeIdentifier(c))
                .collect(Collectors.joining(", "));
        String sql = "INSERT INTO %s (%s) VALUES (%s) ON CONFLICT (%s) DO UPDATE SET %s"
                .formatted(formattedTarget, colList, placeholders, conflictKeys, updateClause);
        return new MergePlan(sql, bindCols);
    }
}
