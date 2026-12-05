# 1. 시작하기 및 설치 가이드

## 요구 사항

- **JDK**: 21 이상 (Virtual Threads, Record, Pattern Matching 사용)
- **Gradle**: 9.9.3 (프로젝트에 Gradle Wrapper 포함)
- **Spring Boot**: 4.2.0 BOM 기반 (순수 Java 환경에서도 단독 사용 가능)

---

## 빌드 및 의존성 추가

### 1) 로컬 빌드 및 테스트

```bash
# Linux / macOS
./gradlew test
./gradlew publishToMavenLocal

# Windows (PowerShell / CMD)
.\gradlew.bat test
.\gradlew.bat publishToMavenLocal
```

### 2) 소비 프로젝트에 의존성 추가 (`build.gradle.kts`)

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    // 7종 RDBMS 드라이버 + HikariCP + MongoDB Sync Driver 포함
    implementation("com.dbmodule:database-module:2.0.0")

    // 선택적 연동: 프로젝트에서 사용하는 프레임워크만 추가하세요.
    // implementation("org.mybatis.spring.boot:mybatis-spring-boot-starter:4.1.0")
    // implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    // implementation("org.hibernate.orm:hibernate-community-dialects") // Hibernate + SQLite 사용 시
    // implementation("org.springframework.boot:spring-boot-starter-data-mongodb")
}
```

---

## 기본 연결 방식

### 1) URL 기반 연결 (DB 종류 자동 감지 + HikariCP 기본 활성화)

```java
try (DatabaseService db = DatabaseService.of(
        "jdbc:postgresql://localhost:5432/app",
        "postgres",
        "secret")) {

    if (db.testConnection()) {
        System.out.println("연결 성공: " + db.getDatabaseType());
    }
}
```

### 2) `DatabaseConfig` 빌더로 세밀한 설정

```java
DatabaseConfig config = DatabaseConfig.builder()
        .host("db.internal")
        .port(1521)
        .oracleServiceName("ORCLPDB1") // 또는 .oracleSid("ORCL")
        .username("app")
        .password("secret")
        .poolName("oracle-main-pool")
        .maximumPoolSize(20)
        .minimumIdle(5)
        .connectionTimeoutMs(15_000)
        .defaultQueryTimeoutSeconds(30)
        .defaultBatchSize(1000)
        .build();

try (DatabaseService oracle = DatabaseService.of(config)) {
    // ...
}
```

### 3) 외부 `DataSource` 주입 또는 순수 `DriverManager` 모드

```java
// 기존 DataSource 주입 (DatabaseType 자동 감지, close() 시 외부 DataSource는 닫지 않음)
DatabaseService wrapped = DatabaseService.of(existingDataSource);

// 커넥션 풀 없이 순수 DriverManager 사용 (단발성 CLI/배치 스크립트용)
DatabaseConfig noPool = DatabaseConfig.builder(DatabaseType.H2)
        .database("mem:cli;DB_CLOSE_DELAY=-1")
        .username("sa")
        .usePool(false)
        .build();
```

---

## 다중 DB 통합 관리 (`DatabaseRegistry`)

여러 RDBMS와 MongoDB를 하나의 레지스트리에 등록하고 이름으로 꺼내 사용할 수 있습니다. `try-with-resources` 종료 시 등록된 모든 커넥션 풀이 안전하게 정리됩니다.

```java
try (DatabaseRegistry registry = new DatabaseRegistry()) {
    registry.register("oracle", "jdbc:oracle:thin:@//host:1521/ORCLPDB1", "u", "p")
            .register("mariadb", "jdbc:mariadb://host:3306/shop", "u", "p")
            .register("mssql", "jdbc:sqlserver://host:1433;databaseName=legacy", "u", "p")
            .registerMongo("logs", "mongodb://user:pass@mongo:27017/logdb?authSource=admin");

    // 가상 스레드로 전체 DB 병렬 헬스체크
    Map<String, Boolean> health = registry.healthCheckAll();

    DatabaseService oracle = registry.get("oracle");
    MongoService logs = registry.getMongo("logs");
}
```
