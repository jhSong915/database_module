# 4. MyBatis 4.1.0 & Hibernate ORM 7.x (JPA) 연동 가이드

`DatabaseService`의 커넥션 풀(HikariCP)과 DB 메타데이터를 공유하여 **MyBatis** 또는 **Hibernate / JPA**를 별도의 중복 풀 생성 없이 바로 연동할 수 있습니다.

> **의존성 안내**: 이 모듈은 MyBatis와 Hibernate를 `compileOnly`로 분리해 두었습니다. 사용하는 프로젝트의 `build.gradle.kts`에 필요한 프레임워크만 추가하세요.

---

## 1. MyBatis 4.1.0 연동 (`MyBatisSupport`, `MyBatisTemplate`)

### 소비 프로젝트 의존성

```kotlin
dependencies {
    implementation("com.dbmodule:database-module:2.0.0")
    implementation("org.mybatis.spring.boot:mybatis-spring-boot-starter:4.1.0")
}
```

### 설정 및 사용 예시

`MyBatisSupport`는 다음 항목을 자동으로 구성합니다:
- `DatabaseService.asDataSource()` 공유 (HikariCP 풀 재사용)
- `mapUnderscoreToCamelCase = true` 기본 활성화
- `databaseId` 자동 설정 (`mssql`, `oracle`, `mysql`, `mariadb`, `postgresql`, `sqlite`, `h2`)

```java
MyBatisTemplate mybatis = MyBatisSupport.builder(db)
        .addMapper(UserMapper.class)                  // 어노테이션 매퍼
        .addMappers("com.example.mapper")             // 패키지 일괄 스캔
        .addXmlMapper("mappers/UserMapper.xml")       // 클래스패스 XML 매퍼
        .addTypeAliasesPackage("com.example.dto")
        .build();

// 1) 조회 (자동 세션 정리)
List<UserDto> users = mybatis.withMapper(UserMapper.class, UserMapper::findAll);

// 2) 트랜잭션 (정상 시 commit, 예외 시 자동 rollback)
mybatis.inTransactionVoid(UserMapper.class, mapper -> {
    mapper.insert(1L, "Alice", 1000);
    mapper.insert(2L, "Bob", 2000);
});

// 3) 여러 매퍼를 하나의 트랜잭션으로 실행
mybatis.inSessionVoid(session -> {
    UserMapper userMapper = session.getMapper(UserMapper.class);
    OrderMapper orderMapper = session.getMapper(OrderMapper.class);
    // ...
});

// 4) 고속 BATCH 실행기
mybatis.inBatchTransactionVoid(session -> {
    UserMapper mapper = session.getMapper(UserMapper.class);
    for (UserDto u : largeList) {
        mapper.insert(u.getId(), u.getName(), u.getBalance());
    }
});

// 5) 가상 스레드 비동기 조회
CompletableFuture<List<UserDto>> future = mybatis.withMapperAsync(UserMapper.class, UserMapper::findAll);
```

### 멀티 DB XML 분기 (`databaseId` 자동 선택)

`DatabaseType`에 따라 `databaseId`가 자동 설정되므로 하나의 XML 매퍼에서 DB별 SQL을 깔끔하게 분기할 수 있습니다.

```xml
<select id="selectNow" resultType="string" databaseId="oracle">
    SELECT TO_CHAR(SYSDATE, 'YYYY-MM-DD') FROM DUAL
</select>

<select id="selectNow" resultType="string" databaseId="mysql">
    SELECT DATE_FORMAT(NOW(), '%Y-%m-%d')
</select>

<select id="selectNow" resultType="string" databaseId="mssql">
    SELECT CONVERT(VARCHAR(10), GETDATE(), 23)
</select>
```

---

## 2. Hibernate ORM 7.x / JPA 연동 (`HibernateSupport`, `HibernateTemplate`)

### 소비 프로젝트 의존성

```kotlin
dependencies {
    implementation("com.dbmodule:database-module:2.0.0")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    // SQLite에서 Hibernate 사용 시 추가
    // implementation("org.hibernate.orm:hibernate-community-dialects")
}
```

### 설정 및 사용 예시

`HibernateSupport`는 `persistence.xml` 없이 코드로 `SessionFactory`(겸 표준 JPA `EntityManagerFactory`)를 구성하며, 7종 DB에 맞는 Hibernate 7 공식 `Dialect`를 자동 매핑합니다.

```java
try (DatabaseService db = DatabaseService.of(mariadbConfig);
     HibernateTemplate hibernate = HibernateSupport.builder(db)
             .addEntity(BookEntity.class, AuthorEntity.class)
             .ddlAuto("validate") // none, validate, update, create, create-drop
             .showSql(false)
             .batchSize(50)
             .build()) {

    // 1) Hibernate Session 트랜잭션 (자동 commit / 예외 시 rollback)
    hibernate.inTransactionVoid(session -> {
        session.persist(new BookEntity(1L, "Effective Java", 45000));
    });

    // 2) Hibernate Session 조회 (Hibernate 7 권장 session.find)
    BookEntity book = hibernate.inSession(session -> session.find(BookEntity.class, 1L));

    // 3) 표준 JPA EntityManager API
    hibernate.inEntityManagerTransaction(em -> {
        BookEntity target = em.find(BookEntity.class, 1L);
        target.setPrice(48000);
        return target;
    });

    // 4) 대량 처리를 위한 StatelessSession
    hibernate.inStatelessTransaction(ss -> {
        ss.insert(new BookEntity(2L, "Clean Code", 38000));
        return null;
    });

    // 5) 가상 스레드 비동기 조회
    List<BookEntity> books = hibernate.inSessionAsync(session ->
            session.createQuery("from BookEntity order by id", BookEntity.class).getResultList()
    ).join();
}
```

> **팁**: 일반 CRUD는 Hibernate/MyBatis로 처리하고, 수십만 건 대량 적재·병합만 같은 풀을 공유하는 `db.bulkInsert()` / `db.bulkMerge()`로 혼합 사용하면 생산성과 성능을 모두 잡을 수 있습니다.
