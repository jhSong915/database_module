package com.dbmodule.dialect;

import com.dbmodule.DatabaseType;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Oracle Database(12c+) 구현체.
 * - 큰따옴표 식별자 이스케이프("TABLE")
 * - OFFSET ... ROWS FETCH NEXT ... ROWS ONLY 페이징
 * - MERGE INTO ... USING (SELECT ? AS ... FROM DUAL) S 기반 대량 Upsert
 */
public final class OracleDialect extends AbstractJdbcDialect {

    public static final OracleDialect INSTANCE = new OracleDialect();

    private OracleDialect() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.ORACLE;
    }

    @Override
    public String escapeIdentifier(String name) {
        return quoteDoubleSmart(name);
    }

    @Override
    public PaginationSql applyPagination(String sql, long offset, int limit) {
        String base = stripTrailingSemicolon(sql);
        return new PaginationSql(base + " OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", List.of(offset, limit));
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

        String selectDual = bindCols.stream()
                .map(c -> "? AS " + escapeIdentifier(c))
                .collect(Collectors.joining(", "));
        String onClause = Arrays.stream(keyColumns)
                .map(k -> "T." + escapeIdentifier(k) + " = S." + escapeIdentifier(k))
                .collect(Collectors.joining(" AND "));

        var sql = new StringBuilder();
        sql.append("MERGE INTO ").append(formattedTarget).append(" T ")
                .append("USING (SELECT ").append(selectDual).append(" FROM DUAL) S ")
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
