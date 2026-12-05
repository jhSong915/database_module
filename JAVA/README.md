# Database Module (JDK 21+ / Spring Boot 4.2.0)

**MSSQL, Oracle, MySQL, MariaDB, PostgreSQL, SQLite, H2** 등 7종 RDBMS와 **MongoDB**를 단일 인터페이스로 통합 연결·관리하는 **Java 21+ / Spring Boot 4.2.0** 데이터베이스 라이브러리입니다.

가상 스레드(Virtual Threads) 기반 비동기 I/O, HikariCP 커넥션 풀, DB별 고속 대량 처리(`bulkInsert` / `bulkMerge` / `bulkUpsert`), 그리고 **MyBatis 4.1.0 / Hibernate ORM 7.x (JPA) / Spring Data MongoDB** 연동을 기본 지원합니다.

---

## 주요 특징

- **8종 데이터베이스 통합 지원**: RDBMS 7종 + MongoDB 드라이버 기본 포함 (Spring Boot 4.2.0 BOM 버전 관리)
- **JDK 21+ 최적화**: Virtual Threads(`*Async`), `sealed interface` 방언 계층, `Record` 양방향 자동 매핑, 패턴 매칭 스칼라 변환
- **다중 DB 통합 레지스트리 (`DatabaseRegistry`)**: 여러 RDBMS와 MongoDB를 논리적 이름으로 동시 등록·조회·가상 스레드 병렬 헬스체크·일괄 종료
- **Named Parameter & 양방향 매퍼**: `@param` / `:param` 파싱(PostgreSQL `::`, MySQL `:=`, `@@`, 리터럴/주석 안전 처리) 및 `snake_case` ↔ `camelCase` 자동 매핑
- **DB 방언별 고속 Bulk 처리**:
  - MSSQL: 네이티브 `SQLServerBulkCopy` + `#TempBulk` & `MERGE`
  - Oracle: `MERGE INTO ... USING (SELECT ... FROM DUAL)` 배치
  - MySQL 8 / MariaDB: `ON DUPLICATE KEY UPDATE` (`AS __src` / `VALUES(col)` 자동 분기)
  - PostgreSQL / SQLite: `ON CONFLICT (...) DO UPDATE SET / DO NOTHING`
  - H2: SQL:2003 표준 `MERGE INTO ... USING (VALUES ...)`
  - MongoDB: `ReplaceOneModel` + `upsert=true` 기반 `bulkUpsert`
- **ORM / ODM 간편 연동**: `MyBatisSupport` (4.1.0, `databaseId` 자동 분기), `HibernateSupport` (ORM 7.x / JPA), `SpringDataMongoSupport` — 모두 동일 커넥션 풀 공유
- **Spring Boot 4.2.0 Auto-Configuration**: `application.yml`만으로 멀티 RDBMS + 멀티 MongoDB 자동 구성 및 표준 `spring.datasource.*` 자동 래핑

---

## 지원 데이터베이스 및 기술 스택

| 구분 | 항목 | 비고 |
| --- | --- | --- |
| **Runtime** | Java 21+ | Virtual Threads, Record, Sealed Types |
| **Framework** | Spring Boot 4.2.0 (BOM) | Spring Framework 7.1, Auto-Configuration |
| **Build** | Gradle 9.9.3 | Wrapper 포함 (`./gradlew`) |
| **RDBMS (7종)** | MSSQL, Oracle, MySQL, MariaDB, PostgreSQL, SQLite, H2 | 공식 JDBC 드라이버 기본 포함 + HikariCP |
| **NoSQL** | MongoDB | `mongodb-driver-sync` 5.x 기본 포함 |
| **ORM / ODM (선택)** | MyBatis 4.1.0, Hibernate ORM 7.x (JPA), Spring Data MongoDB | `compileOnly` 분리 — 필요한 것만 추가해 사용 |

---

## 빠른 시작

### 1. JAR 빌드 및 배포

```bash
# 테스트 포함 JAR 빌드 -> build/libs/database-module-2.0.0.jar (+ sources/javadoc JAR)
./gradlew clean build

# 로컬 Maven 저장소(~/.m2)에 배포 (Windows: .\gradlew.bat publishToMavenLocal)
./gradlew publishToMavenLocal
```

> GitHub Packages, 사내 Nexus/Artifactory 배포 및 GitHub Actions 자동 배포 설정은 [JAR 빌드 및 배포 가이드](md/06-build-and-publish.md)를 참고하세요.

다른 프로젝트에서 참조 (`build.gradle.kts`):

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation("com.dbmodule:database-module:2.0.0")

    // 선택: 필요한 ORM / ODM만 추가
    // implementation("org.mybatis.spring.boot:mybatis-spring-boot-starter:4.1.0")
    // implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    // implementation("org.springframework.boot:spring-boot-starter-data-mongodb")
}
```

### 2. 순수 Java 사용 예시

```java
// 단일 RDBMS 연결 (URL로 DB 종류 자동 감지 + HikariCP 자동 구성)
try (DatabaseService db = DatabaseService.of(
        DatabaseConfig.builder()
                .host("db.internal").port(1521).oracleServiceName("ORCLPDB1")
                .username("app").password("secret")
                .maximumPoolSize(20)
                .build())) {

    record UserDto(long id, String userName, boolean active) {}

    List<UserDto> users = db.queryPageForList(
            "SELECT id, user_name, active FROM users WHERE active = :active ORDER BY id",
            UserDto.class,
            Map.of("active", true),
            0, 20
    );
}
```

### 3. Spring Boot 4.2.0 멀티 DB 설정 예시 (`application.yml`)

```yaml
dbmodule:
  primary: oracle
  databases:
    oracle:
      host: db.internal
      port: 1521
      oracle-service-name: ORCLPDB1
      username: app
      password: secret
    mariadb:
      url: jdbc:mariadb://localhost:3306/shop
      username: shop
      password: secret
  primary-mongo: main
  mongodb:
    main:
      uri: mongodb://user:pass@localhost:27017/appdb?authSource=admin
      max-pool-size: 20
```

```java
@Service
public class OrderSyncService {
    private final DatabaseService primaryDb; // dbmodule.primary (oracle)
    private final MongoService primaryMongo; // dbmodule.primary-mongo (main)
    private final DatabaseRegistry registry; // 전체 RDBMS + MongoDB 레지스트리

    public OrderSyncService(DatabaseService primaryDb, MongoService primaryMongo, DatabaseRegistry registry) {
        this.primaryDb = primaryDb;
        this.primaryMongo = primaryMongo;
        this.registry = registry;
    }
}
```

---

## 상세 사용 가이드 (`/md`)

기능별 자세한 사용법과 예제는 `md/` 폴더의 문서를 참고하세요.

1. [시작하기 및 설치 가이드](md/01-getting-started.md) — 요구사항, 빌드/배포, 기본 연결 방식, `DatabaseRegistry` 멀티 DB 관리
2. [RDBMS 통합 사용 가이드](md/02-rdbms-guide.md) — 7종 DB 연결, Named Parameter, Record/POJO 매핑, 페이징, 다중 ResultSet, 트랜잭션, Bulk Insert/Merge, 비동기 API
3. [MongoDB 사용 가이드](md/03-mongodb-guide.md) — `MongoConfig`, CRUD/집계, `DocumentMapper`, `bulkUpsert`, 트랜잭션, `SpringDataMongoSupport`
4. [MyBatis 4.1.0 & Hibernate 7 연동 가이드](md/04-orm-integration.md) — `MyBatisSupport`/`MyBatisTemplate`, `databaseId` 멀티 DB XML 분기, `HibernateSupport`/`HibernateTemplate`, JPA `EntityManager`
5. [Spring Boot 4.2.0 자동 구성 가이드](md/05-spring-boot-guide.md) — `application.yml` 전체 프로퍼티 레퍼런스, 멀티 DB·표준 `spring.datasource` 연동, 헬스 체크
6. [JAR 빌드 및 배포 가이드](md/06-build-and-publish.md) — JAR 패키징(`jar`/`sources`/`javadoc`), 로컬 Maven, GitHub Packages, GitHub Actions, 사내 Nexus/Artifactory 배포

---

## 프로젝트 구조

```text
src/main/java/com/dbmodule/
├── DatabaseConfig.java             # RDBMS 연결 및 HikariCP 설정 빌더
├── DatabaseService.java            # RDBMS 통합 서비스 (동기/가상 스레드 비동기)
├── DatabaseRegistry.java           # RDBMS 7종 + MongoDB 통합 레지스트리
├── DatabaseType.java               # 7종 RDBMS 메타데이터·URL 감지·ORM 매핑
├── TransactionSession.java         # 단일 트랜잭션 세션 컨텍스트
├── dialect/                        # Sealed DatabaseDialect + 7개 DB 구현체
├── sql/                            # NamedParameterParser, SqlSplitter
├── mapping/                        # ObjectMapper(Record/POJO), ScalarConverter
├── nosql/mongodb/                  # MongoConfig, MongoService, DocumentMapper, SpringDataMongoSupport
├── orm/mybatis/                    # MyBatisSupport, MyBatisTemplate (MyBatis 4.1.0)
├── orm/hibernate/                  # HibernateSupport, HibernateTemplate (Hibernate ORM 7.x)
└── autoconfigure/                  # Spring Boot 4.2.0 Auto-Configuration & Properties
```
