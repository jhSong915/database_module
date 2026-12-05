package com.dbmodule;

import com.dbmodule.dialect.DatabaseDialect;
import com.dbmodule.dialect.MergePlan;
import com.dbmodule.dialect.PaginationSql;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DialectAndConfigTest {

    @ParameterizedTest
    @EnumSource(DatabaseType.class)
    void allSevenJdbcDriversAreBundledAndLoadable(DatabaseType type) {
        assertDoesNotThrow(() -> Class.forName(type.driverClassName()),
                () -> "드라이버 로딩 실패: " + type + " (" + type.driverClassName() + ")");
    }

    @Test
    void detectsAllDatabaseTypesFromJdbcUrls() {
        assertEquals(DatabaseType.MSSQL, DatabaseType.detectFromUrl("jdbc:sqlserver://localhost:1433;databaseName=app"));
        assertEquals(DatabaseType.ORACLE, DatabaseType.detectFromUrl("jdbc:oracle:thin:@//localhost:1521/ORCLPDB1"));
        assertEquals(DatabaseType.MYSQL, DatabaseType.detectFromUrl("jdbc:mysql://localhost:3306/app"));
        assertEquals(DatabaseType.MARIADB, DatabaseType.detectFromUrl("jdbc:mariadb://localhost:3306/app"));
        assertEquals(DatabaseType.POSTGRESQL, DatabaseType.detectFromUrl("jdbc:postgresql://localhost:5432/app"));
        assertEquals(DatabaseType.SQLITE, DatabaseType.detectFromUrl("jdbc:sqlite::memory:"));
        assertEquals(DatabaseType.H2, DatabaseType.detectFromUrl("jdbc:h2:mem:testdb"));
    }

    @Test
    void buildsJdbcUrlsFromBuilderIncludingOracleServiceNameAndSid() {
        DatabaseConfig oracleService = DatabaseConfig.builder()
                .host("db.internal")
                .port(1521)
                .oracleServiceName("FREEPDB1")
                .username("scott")
                .password("tiger")
                .build();
        assertEquals(DatabaseType.ORACLE, oracleService.type());
        assertEquals("jdbc:oracle:thin:@//db.internal:1521/FREEPDB1", oracleService.jdbcUrl());

        DatabaseConfig oracleSid = DatabaseConfig.builder()
                .host("db.internal")
                .oracleSid("ORCL")
                .build();
        assertEquals("jdbc:oracle:thin:@db.internal:1521:ORCL", oracleSid.jdbcUrl());

        DatabaseConfig mysql = DatabaseConfig.builder(DatabaseType.MYSQL)
                .host("localhost")
                .database("shop")
                .build();
        assertTrue(mysql.jdbcUrl().startsWith("jdbc:mysql://localhost:3306/shop"));

        DatabaseConfig mariadb = DatabaseConfig.builder(DatabaseType.MARIADB)
                .host("localhost")
                .port(3307)
                .database("shop")
                .build();
        assertEquals("jdbc:mariadb://localhost:3307/shop", mariadb.jdbcUrl());

        DatabaseConfig pg = DatabaseConfig.builder(DatabaseType.POSTGRESQL)
                .host("localhost")
                .database("analytics")
                .build();
        assertTrue(pg.jdbcUrl().startsWith("jdbc:postgresql://localhost:5432/analytics"));
    }

    @Test
    void formatsIdentifiersAndPaginationPerDialect() {
        // MSSQL
        DatabaseDialect mssql = DatabaseDialect.of(DatabaseType.MSSQL);
        assertEquals("[dbo].[Users]", mssql.formatTableName("dbo.Users"));
        PaginationSql mssqlPage = mssql.applyPagination("SELECT * FROM Users ORDER BY id;", 20, 10);
        assertEquals("SELECT * FROM Users ORDER BY id OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", mssqlPage.sql());
        assertEquals(List.of(20L, 10), mssqlPage.trailingParams());

        // Oracle
        DatabaseDialect oracle = DatabaseDialect.of(DatabaseType.ORACLE);
        assertEquals("HR.EMPLOYEES", oracle.formatTableName("HR.EMPLOYEES"));
        assertEquals("\"ORDER\"", oracle.escapeIdentifier("ORDER"));
        PaginationSql oraclePage = oracle.applyPagination("SELECT * FROM EMPLOYEES ORDER BY ID", 10, 5);
        assertEquals("SELECT * FROM EMPLOYEES ORDER BY ID OFFSET ? ROWS FETCH NEXT ? ROWS ONLY", oraclePage.sql());
        assertEquals(List.of(10L, 5), oraclePage.trailingParams());

        // MySQL & MariaDB
        DatabaseDialect mysql = DatabaseDialect.of(DatabaseType.MYSQL);
        assertEquals("`shop`.`orders`", mysql.formatTableName("shop.orders"));
        PaginationSql mysqlPage = mysql.applyPagination("SELECT * FROM orders ORDER BY id", 40, 20);
        assertEquals("SELECT * FROM orders ORDER BY id LIMIT ? OFFSET ?", mysqlPage.sql());
        assertEquals(List.of(20, 40L), mysqlPage.trailingParams());

        // PostgreSQL
        DatabaseDialect pg = DatabaseDialect.of(DatabaseType.POSTGRESQL);
        assertEquals("public.users", pg.formatTableName("public.users"));
        assertEquals("\"user\"", pg.escapeIdentifier("user"));
        PaginationSql pgPage = pg.applyPagination("SELECT * FROM users ORDER BY id", 0, 50);
        assertEquals("SELECT * FROM users ORDER BY id LIMIT ? OFFSET ?", pgPage.sql());
        assertEquals(List.of(50, 0L), pgPage.trailingParams());
    }

    @Test
    void buildsMergePlansForAllSevenDatabases() {
        List<String> cols = List.of("id", "name", "score");
        String[] keys = {"id"};
        String[] updates = {"name", "score"};
        String[] inserts = {"id", "name", "score"};

        MergePlan mssql = DatabaseDialect.of(DatabaseType.MSSQL).buildMergePlan("dbo.users", cols, keys, updates, inserts);
        assertTrue(mssql.sql().contains("MERGE INTO [dbo].[users] AS T"));
        assertTrue(mssql.sql().contains("WHEN MATCHED THEN UPDATE SET T.[name] = S.[name], T.[score] = S.[score]"));
        assertTrue(mssql.sql().contains("WHEN NOT MATCHED BY TARGET THEN INSERT"));

        MergePlan oracle = DatabaseDialect.of(DatabaseType.ORACLE).buildMergePlan("USERS", cols, keys, updates, inserts);
        assertTrue(oracle.sql().contains("MERGE INTO USERS T USING (SELECT ? AS id, ? AS name, ? AS score FROM DUAL) S"));
        assertTrue(oracle.sql().contains("WHEN MATCHED THEN UPDATE SET T.name = S.name, T.score = S.score"));
        assertTrue(oracle.sql().contains("WHEN NOT MATCHED THEN INSERT (id, name, score) VALUES (S.id, S.name, S.score)"));

        MergePlan mysql = DatabaseDialect.of(DatabaseType.MYSQL).buildMergePlan("users", cols, keys, updates, inserts);
        assertTrue(mysql.sql().contains("AS `__src` ON DUPLICATE KEY UPDATE `name` = `__src`.`name`, `score` = `__src`.`score`"));

        MergePlan mariadb = DatabaseDialect.of(DatabaseType.MARIADB).buildMergePlan("users", cols, keys, updates, inserts);
        assertTrue(mariadb.sql().contains("ON DUPLICATE KEY UPDATE `name` = VALUES(`name`), `score` = VALUES(`score`)"));

        MergePlan pg = DatabaseDialect.of(DatabaseType.POSTGRESQL).buildMergePlan("users", cols, keys, updates, inserts);
        assertTrue(pg.sql().contains("ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, score = EXCLUDED.score"));

        MergePlan sqlite = DatabaseDialect.of(DatabaseType.SQLITE).buildMergePlan("users", cols, keys, updates, inserts);
        assertTrue(sqlite.sql().contains("ON CONFLICT (\"id\") DO UPDATE SET \"name\" = EXCLUDED.\"name\", \"score\" = EXCLUDED.\"score\""));

        MergePlan h2 = DatabaseDialect.of(DatabaseType.H2).buildMergePlan("users", cols, keys, updates, inserts);
        assertTrue(h2.sql().contains("MERGE INTO users AS T USING (VALUES (?, ?, ?)) AS S (id, name, score)"));
    }
}
