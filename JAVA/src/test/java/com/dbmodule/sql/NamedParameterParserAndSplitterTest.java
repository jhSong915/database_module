package com.dbmodule.sql;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NamedParameterParserAndSplitterTest {

    @Test
    void parsesColonAndAtNamedParameters() {
        ParsedSql parsed = NamedParameterParser.parse(
                "SELECT * FROM users WHERE id = :id AND status = @status AND role = :role_name"
        );
        assertEquals("SELECT * FROM users WHERE id = ? AND status = ? AND role = ?", parsed.executableSql());
        assertEquals(List.of("id", "status", "role_name"), parsed.paramNames());
    }

    @Test
    void ignoresPostgresCastMysqlAssignSystemVarsStringsAndComments() {
        String sql = """
                -- 주석 안의 :ignoredParam 과 @alsoIgnored
                SELECT id::varchar, @@version, 'test@example.com', 'it''s :not_a_param', "col:name"
                FROM users /* 블록 주석 :nope @nope */
                WHERE (@x := 1) = 1 AND name = :userName AND dept = @deptCode
                """;
        ParsedSql parsed = NamedParameterParser.parse(sql);

        assertEquals(List.of("x", "userName", "deptCode"), parsed.paramNames());
        assertTrue(parsed.executableSql().contains("id::varchar"));
        assertTrue(parsed.executableSql().contains("@@version"));
        assertTrue(parsed.executableSql().contains("'test@example.com'"));
        assertTrue(parsed.executableSql().contains("'it''s :not_a_param'"));
        assertTrue(parsed.executableSql().contains("(? := 1)"));
        assertTrue(parsed.executableSql().contains("name = ? AND dept = ?"));
    }

    @Test
    void splitsMultiSqlPreservingLiteralsAndComments() {
        String multiSql = """
                SELECT 'a;b;c' AS val FROM users WHERE id = :id;
                -- 세미콜론이 포함된 주석; 무시되어야 함
                SELECT /* 블록;주석 */ count(*) FROM orders WHERE user_id = :id;
                """;
        List<String> parts = SqlSplitter.split(multiSql);
        assertEquals(2, parts.size());
        assertTrue(parts.get(0).contains("'a;b;c'"));
        assertTrue(parts.get(1).contains("FROM orders"));
    }
}
