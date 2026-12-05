# 5. Spring Boot 4.2.0 자동 구성 가이드

이 모듈은 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`를 통해 **Spring Boot 4.2.0** 자동 구성을 제공합니다.

---

## 1. 두 가지 동작 모드

### 모드 A: `dbmodule.*` 다중 DB 선언적 설정 (권장)

`dbmodule.databases.*` 또는 `dbmodule.mongodb.*`를 작성하면 Spring Boot 4의 기본 `DataSourceAutoConfiguration` / `MongoAutoConfiguration`보다 먼저 자동 구성됩니다.

- **`DatabaseRegistry`**: 설정된 모든 RDBMS + MongoDB를 단일 빈으로 등록 (앱 종료 시 자동 `close()`)
- **`@Primary DatabaseService` & `@Primary DataSource`**: `dbmodule.primary`(미지정 시 첫 번째 DB)를 기본 빈으로 노출 → `JdbcTemplate`, Spring Data JPA(Hibernate 7), MyBatis 4.1.0 Starter가 이 `DataSource`를 자동 인식
- **`@Primary MongoService` & `@Primary MongoClient`**: `dbmodule.primary-mongo`(미지정 시 첫 번째 MongoDB)를 기본 빈으로 노출 → Spring Data MongoDB(`MongoTemplate`, `MongoRepository`)가 자동 인식

### 모드 B: 기존 `spring.datasource.*` 자동 래핑

`dbmodule.databases`를 설정하지 않고 Spring Boot 기본 `spring.datasource.*`만 사용하는 기존 프로젝트에 이 모듈을 추가하면, Spring Boot가 생성한 `DataSource`를 자동으로 감싸 `DatabaseService`와 `DatabaseRegistry` (`"default"`) 빈을 제공합니다.

> `spring.datasource.*`(기본 RDBMS) + `dbmodule.mongodb.*`(추가 MongoDB) 혼합 구성도 자동으로 단일 `DatabaseRegistry`에 통합됩니다.

---

## 2. `application.yml` 전체 프로퍼티 레퍼런스

```yaml
dbmodule:
  enabled: true                   # false 지정 시 모듈 자동 구성 전체 비활성화
  primary: oracle                 # 기본(@Primary) RDBMS 이름 (미지정 시 첫 번째 항목)
  databases:
    oracle:
      type: ORACLE                # URL에 접두사가 있으면 생략 가능 (자동 감지)
      host: db.internal
      port: 1521
      oracle-service-name: ORCLPDB1 # SID 방식은 oracle-sid 사용
      username: app
      password: ${ORACLE_PASSWORD}
      use-pool: true              # 기본값 true (HikariCP)
      pool-name: oracle-main
      maximum-pool-size: 20
      minimum-idle: 5
      connection-timeout-ms: 30000
      idle-timeout-ms: 600000
      max-lifetime-ms: 1800000
      default-query-timeout-seconds: 30
      default-batch-size: 1000
      properties:                 # 드라이버별 추가 DataSource 속성
        oracle.net.CONNECT_TIMEOUT: "5000"

    mariadb:
      url: jdbc:mariadb://localhost:3306/shop
      username: shop
      password: ${MARIADB_PASSWORD}
      maximum-pool-size: 15

    mssql:
      url: jdbc:sqlserver://localhost:1433;databaseName=legacy;encrypt=true;trustServerCertificate=true
      username: sa
      password: ${MSSQL_PASSWORD}

  primary-mongo: main             # 기본(@Primary) MongoDB 이름 (미지정 시 첫 번째 항목)
  mongodb:
    main:
      uri: mongodb://user:pass@mongo.internal:27017/appdb?authSource=admin
      application-name: main-app
      max-pool-size: 30
      min-pool-size: 5
      connect-timeout-ms: 10000
      read-timeout-ms: 30000
      server-selection-timeout-ms: 10000

    logs:
      host: log-mongo.internal
      port: 27017
      database: logdb
      username: loguser
      password: ${MONGO_LOG_PASSWORD}
      auth-source: admin
```

---

## 3. Spring 서비스에서 주입 및 활용

```java
@Service
public class MultiDbSyncService {

    private final DatabaseService primaryDb; // dbmodule.primary (oracle)
    private final MongoService primaryMongo; // dbmodule.primary-mongo (main)
    private final DatabaseRegistry registry; // 전체 RDBMS + MongoDB 조회

    public MultiDbSyncService(
            DatabaseService primaryDb,
            MongoService primaryMongo,
            DatabaseRegistry registry
    ) {
        this.primaryDb = primaryDb;
        this.primaryMongo = primaryMongo;
        this.registry = registry;
    }

    public Map<String, Boolean> checkAllDatabases() {
        // 모든 RDBMS + MongoDB를 Virtual Threads로 병렬 헬스체크
        return registry.healthCheckAll();
    }

    public void syncOrderToMariaAndMongo(long orderId) throws SQLException {
        var order = primaryDb.queryForObject(
                "SELECT * FROM ORDERS WHERE ORDER_ID = :id",
                Map.class,
                Map.of("id", orderId)
        ).orElseThrow();

        DatabaseService mariadb = registry.get("mariadb");
        mariadb.execute(
                "UPDATE orders_mirror SET status = :status WHERE order_id = :id",
                Map.of("status", order.get("STATUS"), "id", orderId)
        );

        primaryMongo.bulkUpsert("order_snapshots", List.of(order), "ORDER_ID");
    }
}
```
