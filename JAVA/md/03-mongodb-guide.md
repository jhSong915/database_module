# 3. MongoDB 사용 가이드

`com.dbmodule.nosql.mongodb` 패키지는 MongoDB 공식 Java Sync Driver (`mongodb-driver-sync`)를 기반으로 CRUD, 집계, 고속 대량 Upsert, Record/POJO 매핑, 가상 스레드 비동기 실행 및 Spring Data MongoDB 연동을 제공합니다.

---

## 1. 연결 설정 (`MongoConfig` & `MongoService`)

### URI로 연결

```java
try (MongoService mongo = MongoService.of("mongodb://user:pass@localhost:27017/appdb?authSource=admin")) {
    boolean alive = mongo.testConnection(); // { ping: 1 } 실행
}
```

### 빌더로 상세 풀/타임아웃 설정

```java
MongoConfig config = MongoConfig.builder()
        .host("mongo.internal")
        .port(27017)
        .database("logs")
        .username("admin")
        .password("secret")
        .authSource("admin")
        .applicationName("order-service")
        .maxPoolSize(30)
        .minPoolSize(5)
        .connectTimeoutMs(10_000)
        .readTimeoutMs(30_000)
        .serverSelectionTimeoutMs(10_000)
        .build();

try (MongoService mongo = MongoService.of(config)) {
    // ...
}
```

---

## 2. CRUD, 정렬·페이징, Record/POJO 자동 매핑

`DocumentMapper`가 `_id` ↔ `id`, `ObjectId` ↔ `String`, `Date` ↔ `LocalDateTime`/`Instant`, `Enum` 변환을 자동으로 처리합니다.

```java
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;

enum EventLevel { INFO, WARN, ERROR }
record AuditEvent(String id, String serviceName, EventLevel level, int count, LocalDateTime createdAt) {}

// 단건 / 다건 삽입 (Document, Map, Record, POJO 모두 가능)
mongo.insertOne("events", new AuditEvent("evt-1", "billing", EventLevel.ERROR, 1, LocalDateTime.now()));
mongo.insertMany("events", List.of(
        Map.of("_id", "evt-2", "serviceName", "auth", "level", "INFO", "count", 3),
        Map.of("_id", "evt-3", "serviceName", "order", "level", "WARN", "count", 2)
));

// Record 리스트 조회 (필터 + 정렬 + 페이징)
List<AuditEvent> errors = mongo.findForList(
        "events",
        Filters.eq("level", "ERROR"),
        Sorts.descending("createdAt"),
        0,  // skip
        20, // limit
        AuditEvent.class
);

// 단건 조회
Optional<AuditEvent> one = mongo.findOne("events", Filters.eq("_id", "evt-1"), AuditEvent.class);

// 수정 / 삭제 / 카운트
mongo.updateOne("events", Filters.eq("_id", "evt-1"), Updates.inc("count", 1));
mongo.deleteMany("events", Filters.eq("level", "INFO"));
long total = mongo.count("events", Filters.empty());
```

---

## 3. 집계 파이프라인 (`aggregate`) & 고속 대량 Upsert (`bulkUpsert`)

```java
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Accumulators;

// 집계 파이프라인
List<Document> stats = mongo.aggregate("events", List.of(
        Aggregates.match(Filters.gte("count", 1)),
        Aggregates.group("$serviceName", Accumulators.sum("total", "$count"))
));

// 고속 대량 Upsert (ReplaceOneModel + upsert=true 배치 처리)
mongo.bulkUpsert(
        "events",
        List.of(
                Map.of("_id", "evt-1", "serviceName", "billing", "level", "ERROR", "count", 10),
                Map.of("_id", "evt-4", "serviceName", "shipping", "level", "INFO", "count", 1)
        ),
        "_id" // 매칭 기준 키 필드
);
```

---

## 4. 트랜잭션 & Virtual Threads 비동기

ReplicaSet 또는 Sharded Cluster 환경에서 멀티 도큐먼트 트랜잭션을 지원합니다.

```java
// 멀티 도큐먼트 트랜잭션
mongo.inTransaction(session -> {
    mongo.collection("accounts").updateOne(session, Filters.eq("_id", "A"), Updates.inc("balance", -100));
    mongo.collection("accounts").updateOne(session, Filters.eq("_id", "B"), Updates.inc("balance", 100));
    return true;
});

// 가상 스레드 기반 비동기 조회/Upsert
CompletableFuture<List<AuditEvent>> future = mongo.findForListAsync("events", Filters.empty(), AuditEvent.class);
CompletableFuture<Boolean> ping = mongo.testConnectionAsync();
```

---

## 5. Spring Data MongoDB (`MongoTemplate`) 연동

`SpringDataMongoSupport`를 사용하면 `MongoService`와 동일한 `MongoClient` 커넥션 풀을 공유하는 `MongoTemplate`을 즉시 생성할 수 있습니다. (소비 프로젝트에 `spring-boot-starter-data-mongodb` 추가 필요)

```java
MongoTemplate mongoTemplate = SpringDataMongoSupport.createTemplate(mongoService);
```
