package com.dbmodule.dialect;

import com.dbmodule.DatabaseType;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * H2 Database(2.x) 방언 구현체.
 * - 큰따옴표 식별자 이스케이프("TABLE")
 * - LIMIT ? OFFSET ? 페이징
 * - SQL:2003 표준 MERGE INTO ... USING (VALUES (...)) AS S(...) 기반 대량 Upsert
 */
public final class H2Dialect extends AbstractJdbcDialect {

    public static final H2Dialect INSTANCE = new H2Dialect();

    private H2Dialect() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.H2;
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
        boolean hasUpdate = updateColumns != null && updateColumns.length > 0;
        boolean hasInsert = insertColumns != null && insertColumns.length > 0;
        if (!hasUpdate && !hasInsert) {
            throw new IllegalArgumentException("updateColumns 또는 insertColumns 중 하나는 반드시 지정해야 합니다.");
        }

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

        if (hasUpdate) {
            String updateClause = Arrays.stream(updateColumns)
                    .map(c -> "T." + escapeIdentifier(c) + " = S." + escapeIdentifier(c))
                    .collect(Collectors.joining(", "));
            sql.append(" WHEN MATCHED THEN UPDATE SET ").append(updateClause);
        }

        if (hasInsert) {
            String insCols = Arrays.stream(insertColumns).map(this::escapeIdentifier).collect(Collectors.joining(", "));
            String srcCols = Arrays.stream(insertColumns).map(c -> "S." + escapeIdentifier(c)).collect(Collectors.joining(", "));
            sql.append(" WHEN NOT MATCHED THEN INSERT (").append(insCols).append(") VALUES (").append(srcCols).append(")");
        }

        return new MergePlan(sql.toString(), bindCols);
    }
}
