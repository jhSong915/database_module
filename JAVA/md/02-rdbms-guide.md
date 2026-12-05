# 2. RDBMS 통합 사용 가이드

`DatabaseService`는 **MSSQL, Oracle, MySQL, MariaDB, PostgreSQL, SQLite, H2** 7종 RDBMS에 대해 동일한 API를 제공합니다.

---

## 1. DB별 JDBC URL 및 빌더 예시

| DB | `DatabaseType` | 기본 포트 | URL 예시 |
| --- | --- | --- | --- |
| MSSQL | `MSSQL` | 1433 | `jdbc:sqlserver://localhost:1433;databaseName=app;encrypt=true;trustServerCertificate=true` |
| Oracle | `ORACLE` | 1521 | `jdbc:oracle:thin:@//localhost:1521/ORCLPDB1` (서비스명) / `jdbc:oracle:thin:@localhost:1521:ORCL` (SID) |
| MySQL | `MYSQL` | 3306 | `jdbc:mysql://localhost:3306/app?rewriteBatchedStatements=true` |
| MariaDB | `MARIADB` | 3306 | `jdbc:mariadb://localhost:3306/app` |
| PostgreSQL | `POSTGRESQL` | 5432 | `jdbc:postgresql://localhost:5432/app?reWriteBatchedInserts=true` |
| SQLite | `SQLITE` | - | `jdbc:sqlite:/path/to/app.db` 또는 `jdbc:sqlite::memory:` (기본 풀 크기 `1` 자동 설정) |
| H2 | `H2` | - | `jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1` |

---

## 2. Named Parameter 및 조회

`:param`과 `@param` 문법을 모두 지원합니다. 문자열 리터럴(`'...'`), 주석(`--`, `/* */`), PostgreSQL 캐스팅(`::varchar`), MySQL 대입(`:=`), 시스템 변수(`@@version`)는 자동으로 보호됩니다.

파라미터 객체로는 `Map`, Java 21 `Record`, 일반 `POJO`를 그대로 전달할 수 있습니다.

```java
record UserFilter(String role, boolean active) {}
record UserDto(long id, String userName, boolean active, BigDecimal balance, LocalDateTime createdAt) {}

// 1) Record / POJO 자동 매핑 (snake_case <-> camelCase 자동 일치)
List<UserDto> users = db.queryForList(
        "SELECT id, user_name, active, balance, created_at FROM users WHERE role = :role AND active = @active",
        UserDto.class,
        new UserFilter("ADMIN", true)
);

// 2) 단건 조회 (Optional)
Optional<UserDto> user = db.queryForObject(
        "SELECT * FROM users WHERE id = :id",
        UserDto.class,
        Map.of("id", 1L)
);

// 3) Map 리스트 조회
List<Map<String, Object>> rows = db.query("SELECT * FROM users WHERE active = :active", Map.of("active", true));

// 4) 람다 직접 매핑 (SQLException try-catch 불필요)
List<String> names = db.queryMap(
        "SELECT user_name FROM users ORDER BY id",
        rs -> rs.getString("user_name"),
        null
);

// 5) 스칼라 조회 (Oracle NUMBER/CLOB, SQLite 날짜·불리언 자동 변환)
Integer count = db.scalar("SELECT COUNT(*) FROM users", Integer.class);
```

---

## 3. DB 방언별 자동 페이징 & 다중 SELECT

### 페이징 (`queryPage` / `queryPageForList`)

- MSSQL / Oracle: `OFFSET ? ROWS FETCH NEXT ? ROWS ONLY` 자동 적용
- MySQL / MariaDB / PostgreSQL / SQLite / H2: `LIMIT ? OFFSET ?` 자동 적용

```java
// offset=20, limit=10
List<UserDto> page3 = db.queryPageForList(
        "SELECT id, user_name, active, balance, created_at FROM users ORDER BY id",
        UserDto.class,
        null,
        20,
        10
);
```

### 다중 SELECT (`queryMultiple`)

MSSQL 및 `allowMultiQueries=true`가 설정된 MySQL/MariaDB에서는 1회 통신으로 처리하며, Oracle/PostgreSQL/SQLite/H2에서는 동일 커넥션에서 안전하게 순차 실행합니다.

```java
Map<String, List<Map<String, Object>>> dataSet = db.queryMultiple("""
        SELECT * FROM users WHERE active = true;
        SELECT COUNT(*) AS total FROM orders;
        """,
        new String[]{"ActiveUsers", "OrderSummary"},
        null
);
```

---

## 4. CUD, 생성 키 반환, 배치 실행

```java
// 단건 CUD
int updated = db.execute("UPDATE users SET active = :active WHERE id = :id", Map.of("active", false, "id", 1L));

// INSERT 후 생성된 PK 반환
Long newId = db.executeAndReturnKey(
        "INSERT INTO users (user_name, active) VALUES (:name, :active)",
        Long.class,
        Map.of("name", "Alice", "active", true)
);

// Oracle에서 ROWID 대신 실제 키 컬럼 반환 시 키 컬럼명 명시
Long oracleId = db.executeAndReturnKey(
        "INSERT INTO users (user_name) VALUES (:name)",
        "ID",
        Long.class,
        Map.of("name", "Alice"),
        30
);

// Named Parameter 배치 실행 (자동 트랜잭션)
int[] counts = db.executeBatch(
        "INSERT INTO logs (code, message) VALUES (:code, :msg)",
        List.of(
                Map.of("code", "INFO", "msg", "Started"),
                Map.of("code", "WARN", "msg", "High memory")
        )
);
```

---

## 5. 트랜잭션 (`inTransaction`)

`TransactionSession`을 통해 트랜잭션 블록 안에서도 `query`, `queryForList`, `execute`, `bulkInsert`, `bulkMerge`를 동일하게 사용할 수 있으며, 예외 발생 시 자동 롤백됩니다.

```java
Long orderId = db.inTransaction(tx -> {
    Long id = tx.executeAndReturnKey(
            "INSERT INTO orders (user_id, amount) VALUES (:userId, :amount)",
            Long.class,
            Map.of("userId", 1L, "amount", 50000)
    );
    tx.execute(
            "UPDATE users SET balance = balance - :amount WHERE id = :userId",
            Map.of("userId", 1L, "amount", 50000)
    );
    return id;
});

// 격리 수준 지정
db.inTransactionVoid(tx -> {
    // ...
}, Connection.TRANSACTION_READ_COMMITTED);
```

---

## 6. 고속 대량 처리 (`bulkInsert` / `bulkMerge`)

`List<Record>`, `List<POJO>`, `List<Map<String, Object>>`, 또는 다른 DB에서 조회한 `ResultSet`을 그대로 넘길 수 있습니다.

```java
record ProductRow(long id, String name, int price) {}

// 1) 대량 삽입 (MSSQL은 SQLServerBulkCopy, 그 외 DB는 JDBC Batch)
db.bulkInsert("products", List.of(
        new ProductRow(1, "Keyboard", 100),
        new ProductRow(2, "Mouse", 50)
));

// 2) 대량 Upsert (7종 DB 각각의 네이티브 MERGE / ON DUPLICATE KEY / ON CONFLICT 자동 생성)
db.bulkMerge(
        "products",
        List.of(
                new ProductRow(1, "Mechanical Keyboard", 150), // 존재하면 UPDATE
                new ProductRow(3, "Monitor", 400)              // 없으면 INSERT
        ),
        new String[]{"id"},                     // keyColumns
        new String[]{"name", "price"},          // updateColumns
        new String[]{"id", "name", "price"}     // insertColumns
);
```

---

## 7. Virtual Threads 비동기 API & SQL 로깅 훅

모든 주요 조회·실행·트랜잭션·Bulk 메서드는 JDK 21 가상 스레드 기반 `*Async` 변형을 제공합니다.

```java
// SQL 실행 로깅 훅
db.setOnExecuting((sql, params) -> log.debug("SQL={} | params={}", sql, params));

// 병렬 비동기 조회
CompletableFuture<Integer> userCount = db.scalarAsync("SELECT COUNT(*) FROM users", Integer.class, null);
CompletableFuture<List<UserDto>> latest = db.queryForListAsync("SELECT * FROM users ORDER BY id DESC", UserDto.class, null);
CompletableFuture.allOf(userCount, latest).join();
```
