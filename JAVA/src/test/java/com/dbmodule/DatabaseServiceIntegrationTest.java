package com.dbmodule;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseServiceIntegrationTest {

    enum Role { ADMIN, USER }

    record UserRecord(
            long id,
            String userName,
            Role role,
            boolean active,
            BigDecimal balance,
            LocalDate birthDate,
            LocalDateTime createdAt
    ) {}

    record UserFilter(String role, boolean active) {}

    static class UserPojo {
        private long id;
        private String userName;
        private boolean active;

        public long getId() { return id; }
        public String getUserName() { return userName; }
        public boolean isActive() { return active; }
    }

    record ProductRow(long id, String name, int price) {}

    @Test
    void fullWorkflowOnH2WithHikariPool() throws Exception {
        String url = "jdbc:h2:mem:h2_full_test;DB_CLOSE_DELAY=-1";
        try (DatabaseService db = DatabaseService.of(url, "sa", "")) {
            assertEquals(DatabaseType.H2, db.getDatabaseType());
            assertTrue(db.testConnection());

            var loggedSqls = new ArrayList<String>();
            db.setOnExecuting((sql, params) -> loggedSqls.add(sql));

            db.execute("""
                    CREATE TABLE users (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY,
                        user_name VARCHAR(100) NOT NULL,
                        role VARCHAR(20) NOT NULL,
                        active BOOLEAN NOT NULL,
                        balance DECIMAL(18,2) NOT NULL,
                        birth_date DATE NOT NULL,
                        created_at TIMESTAMP NOT NULL
                    )
                    """);

            LocalDate birth = LocalDate.of(1995, 5, 20);
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 21, 30, 0);

            // 1. INSERT + 자동 생성 키 반환
            Long id1 = db.executeAndReturnKey("""
                    INSERT INTO users (user_name, role, active, balance, birth_date, created_at)
                    VALUES (:userName, @role, :active, :balance, :birthDate, :createdAt)
                    """, Long.class, Map.of(
                    "userName", "Alice",
                    "role", Role.ADMIN,
                    "active", true,
                    "balance", new BigDecimal("12500.50"),
                    "birthDate", birth,
                    "createdAt", now
            ));
            assertNotNull(id1);
            assertTrue(id1 > 0);

            Long id2 = db.executeAndReturnKey("""
                    INSERT INTO users (user_name, role, active, balance, birth_date, created_at)
                    VALUES (:userName, :role, :active, :balance, :birthDate, :createdAt)
                    """, Long.class, Map.of(
                    "userName", "Bob",
                    "role", Role.USER,
                    "active", false,
                    "balance", new BigDecimal("300.00"),
                    "birthDate", birth,
                    "createdAt", now
            ));
            assertTrue(id2 > id1);

            // 2. Record & POJO 자동 매핑 (snake_case -> camelCase)
            Optional<UserRecord> alice = db.queryForObject(
                    "SELECT * FROM users WHERE id = :id",
                    UserRecord.class,
                    Map.of("id", id1)
            );
            assertTrue(alice.isPresent());
            assertEquals("Alice", alice.get().userName());
            assertEquals(Role.ADMIN, alice.get().role());
            assertTrue(alice.get().active());
            assertEquals(0, new BigDecimal("12500.50").compareTo(alice.get().balance()));
            assertEquals(birth, alice.get().birthDate());
            assertEquals(now, alice.get().createdAt());

            List<UserPojo> pojos = db.queryForList(
                    "SELECT id, user_name, active FROM users WHERE role = :role AND active = @active",
                    UserPojo.class,
                    new UserFilter("ADMIN", true)
            );
            assertEquals(1, pojos.size());
            assertEquals("Alice", pojos.getFirst().getUserName());

            // 3. queryMap 람다 (SQLException 바로 던짐)
            List<String> names = db.queryMap(
                    "SELECT user_name FROM users ORDER BY id",
                    rs -> rs.getString("user_name"),
                    null
            );
            assertEquals(List.of("Alice", "Bob"), names);

            // 4. Scalar + 패턴 매칭 변환
            Integer totalCount = db.scalar("SELECT COUNT(*) FROM users", Integer.class);
            assertEquals(2, totalCount);

            // 5. queryMultiple (세미콜론 다중 조회)
            var multi = db.queryMultiple("""
                    SELECT * FROM users WHERE active = true;
                    SELECT COUNT(*) AS cnt FROM users;
                    """, new String[]{"ActiveUsers", "Summary"}, null);
            assertEquals(1, multi.get("ActiveUsers").size());
            assertEquals(2L, ((Number) multi.get("Summary").getFirst().get("CNT")).longValue());

            // 6. 페이징 조회
            List<UserRecord> page2 = db.queryPageForList("SELECT * FROM users ORDER BY id", UserRecord.class, null, 1, 1);
            assertEquals(1, page2.size());
            assertEquals("Bob", page2.getFirst().userName());

            // 7. 트랜잭션 롤백 검증
            assertThrows(IllegalStateException.class, () -> db.inTransactionVoid(tx -> {
                tx.execute("UPDATE users SET balance = 99999 WHERE id = :id", Map.of("id", id1));
                throw new IllegalStateException("강제 롤백 테스트");
            }));
            BigDecimal balanceAfterRollback = db.scalar(
                    "SELECT balance FROM users WHERE id = :id", BigDecimal.class, Map.of("id", id1));
            assertEquals(0, new BigDecimal("12500.50").compareTo(balanceAfterRollback));

            // 8. Bulk Insert & Bulk Merge (H2 MERGE INTO ... USING VALUES)
            db.execute("CREATE TABLE products (id BIGINT PRIMARY KEY, name VARCHAR(100), price INT)");
            db.bulkInsert("products", List.of(
                    new ProductRow(1, "Keyboard", 100),
                    new ProductRow(2, "Mouse", 50)
            ));
            assertEquals(2, db.scalar("SELECT COUNT(*) FROM products", Integer.class));

            db.bulkMerge(
                    "products",
                    List.of(
                            new ProductRow(1, "Mechanical Keyboard", 150), // UPDATE 대상
                            new ProductRow(3, "Monitor", 400)              // INSERT 대상
                    ),
                    new String[]{"id"},
                    new String[]{"name", "price"},
                    new String[]{"id", "name", "price"}
            );
            List<ProductRow> products = db.queryForList("SELECT id, name, price FROM products ORDER BY id", ProductRow.class);
            assertEquals(3, products.size());
            assertEquals(new ProductRow(1, "Mechanical Keyboard", 150), products.get(0));
            assertEquals(new ProductRow(2, "Mouse", 50), products.get(1));
            assertEquals(new ProductRow(3, "Monitor", 400), products.get(2));

            // 9. Virtual Threads 비동기 병렬 실행
            CompletableFuture<Integer> f1 = db.scalarAsync("SELECT COUNT(*) FROM users", Integer.class, null);
            CompletableFuture<List<ProductRow>> f2 = db.queryForListAsync("SELECT id, name, price FROM products ORDER BY id", ProductRow.class, null);
            CompletableFuture.allOf(f1, f2).join();
            assertEquals(2, f1.join());
            assertEquals(3, f2.join().size());

            assertFalse(loggedSqls.isEmpty());
        }
    }

    @Test
    void fullWorkflowOnSqliteIncludingBulkUpsertAndExternalDataSource() throws Exception {
        // SQLite 메모리 DB는 커넥션 유지가 필요하므로 HikariCP(poolSize=1 기본)와 궁합이 완벽
        DatabaseConfig sqliteConfig = DatabaseConfig.builder(DatabaseType.SQLITE)
                .database(":memory:")
                .build();
        assertEquals(1, sqliteConfig.maximumPoolSize());

        try (DatabaseService sqlite = DatabaseService.of(sqliteConfig)) {
            assertEquals(DatabaseType.SQLITE, sqlite.getDatabaseType());
            assertTrue(sqlite.testConnection());

            sqlite.execute("""
                    CREATE TABLE items (
                        id INTEGER PRIMARY KEY,
                        item_name TEXT NOT NULL,
                        active INTEGER NOT NULL,
                        updated_at TEXT NOT NULL
                    )
                    """);

            LocalDateTime ts = LocalDateTime.of(2026, 12, 5, 22, 0, 0);
            sqlite.executeBatch(
                    "INSERT INTO items (id, item_name, active, updated_at) VALUES (:id, :name, :active, :ts)",
                    List.of(
                            Map.of("id", 1, "name", "Alpha", "active", 1, "ts", ts),
                            Map.of("id", 2, "name", "Beta", "active", 0, "ts", ts)
                    )
            );

            // SQLite ON CONFLICT DO UPDATE 기반 bulkMerge 검증
            sqlite.bulkMerge(
                    "items",
                    List.of(
                            Map.of("id", 1, "item_name", "Alpha-V2", "active", 1, "updated_at", ts.plusHours(1).toString()),
                            Map.of("id", 3, "item_name", "Gamma", "active", 1, "updated_at", ts.plusHours(2).toString())
                    ),
                    new String[]{"id"},
                    new String[]{"item_name", "updated_at"},
                    new String[]{"id", "item_name", "active", "updated_at"}
            );

            record ItemDto(long id, String itemName, boolean active, LocalDateTime updatedAt) {}
            List<ItemDto> rows = sqlite.queryForList("SELECT id, item_name, active, updated_at FROM items ORDER BY id", ItemDto.class);
            assertEquals(3, rows.size());
            assertEquals("Alpha-V2", rows.get(0).itemName());
            assertTrue(rows.get(0).active());
            assertEquals(ts.plusHours(1), rows.get(0).updatedAt());
            assertFalse(rows.get(1).active());
            assertEquals("Gamma", rows.get(2).itemName());
        }

        // 외부 DataSource 주입 시 DatabaseType 자동 감지 + close() 호출 시 외부 DataSource 미종료 검증
        var hc = new HikariConfig();
        hc.setJdbcUrl("jdbc:h2:mem:ext_ds_test;DB_CLOSE_DELAY=-1");
        hc.setUsername("sa");
        try (HikariDataSource externalDs = new HikariDataSource(hc)) {
            DatabaseService svc = DatabaseService.of(externalDs);
            assertEquals(DatabaseType.H2, svc.getDatabaseType());
            assertEquals(1, svc.scalar("SELECT 1", Integer.class));
            svc.close();
            // 외부 DataSource는 여전히 열려 있어야 함
            assertFalse(externalDs.isClosed());
        }
    }

    @Test
    void multiDatabaseRegistryCrossDbTransferAndHealthCheck() throws Exception {
        try (DatabaseRegistry registry = new DatabaseRegistry()) {
            registry.register("source-h2", DatabaseConfig.of("jdbc:h2:mem:reg_src;DB_CLOSE_DELAY=-1", "sa", ""))
                    .register("target-sqlite", DatabaseConfig.builder(DatabaseType.SQLITE).database(":memory:").build());

            Map<String, Boolean> health = registry.healthCheckAll();
            assertEquals(Map.of("source-h2", true, "target-sqlite", true), health);

            DatabaseService src = registry.get("source-h2");
            DatabaseService dst = registry.get("target-sqlite");

            src.execute("CREATE TABLE metrics (id BIGINT PRIMARY KEY, code VARCHAR(50), val INT)");
            src.bulkInsert("metrics", List.of(
                    Map.of("id", 1L, "code", "CPU", "val", 42),
                    Map.of("id", 2L, "code", "MEM", "val", 78)
            ));

            dst.execute("CREATE TABLE metrics (id INTEGER PRIMARY KEY, code TEXT, val INTEGER)");

            // H2 ResultSet -> SQLite로 직접 Bulk Insert 이관
            src.inTransactionVoid(tx -> {
                try (Statement stmt = tx.connection().createStatement();
                     var rs = stmt.executeQuery("SELECT id, code, val FROM metrics ORDER BY id")) {
                    dst.bulkInsert("metrics", rs, 100, 30);
                }
            });

            assertEquals(2, dst.scalar("SELECT COUNT(*) FROM metrics", Integer.class));
            assertEquals(78, dst.scalar("SELECT val FROM metrics WHERE code = :code", Integer.class, Map.of("code", "MEM")));
        }
    }

    @Test
    void pureDriverManagerModeWithoutPool() throws Exception {
        DatabaseConfig noPool = DatabaseConfig.builder(DatabaseType.H2)
                .database("mem:nopool_test;DB_CLOSE_DELAY=-1")
                .username("sa")
                .usePool(false)
                .build();

        try (DatabaseService db = DatabaseService.of(noPool)) {
            assertNull(db.getDataSource());
            assertTrue(db.testConnection());
            assertEquals(42, db.scalar("SELECT 42", Integer.class));
        }
    }
}
