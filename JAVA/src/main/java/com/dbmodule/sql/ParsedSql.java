package com.dbmodule.sql;

import java.util.List;

/**
 * Named Parameter(@name, :name)가 JDBC 표준 위치 파라미터(?)로 치환된 파싱 결과.
 */
public record ParsedSql(String executableSql, List<String> paramNames) {
}
