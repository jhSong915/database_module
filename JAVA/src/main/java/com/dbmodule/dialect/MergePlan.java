package com.dbmodule.dialect;

import java.util.List;

/**
 * DB 방언별 MERGE/UPSERT 실행 계획(SQL 및 파라미터 바인딩 컬럼 순서).
 */
public record MergePlan(String sql, List<String> bindColumns) {
}
