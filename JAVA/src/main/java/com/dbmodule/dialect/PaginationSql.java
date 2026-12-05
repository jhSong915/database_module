package com.dbmodule.dialect;

import java.util.List;

/**
 * 페이징이 적용된 SQL과 말미에 추가 바인딩해야 할 파라미터 목록(LIMIT/OFFSET 순서 포함).
 */
public record PaginationSql(String sql, List<Object> trailingParams) {
}
