package com.dbmodule.orm.hibernate;

import com.dbmodule.DatabaseConfig;
import com.dbmodule.DatabaseService;
import com.dbmodule.DatabaseType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HibernateIntegrationTest {

    @Entity(name = "BookEntity")
    @Table(name = "books")
    public static class BookEntity {
        @Id
        private Long id;

        @Column(name = "book_title", nullable = false)
        private String title;

        @Column(nullable = false)
        private int price;

        public BookEntity() {}

        public BookEntity(Long id, String title, int price) {
            this.id = id;
            this.title = title;
            this.price = price;
        }

        public Long getId() { return id; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public int getPrice() { return price; }
        public void setPrice(int price) { this.price = price; }
    }

    @ParameterizedTest
    @EnumSource(DatabaseType.class)
    void allSevenHibernateDialectClassesAreResolvable(DatabaseType type) {
        assertDoesNotThrow(() -> Class.forName(type.hibernateDialectClassName()),
                () -> "Hibernate Dialect 로드 실패: " + type + " -> " + type.hibernateDialectClassName());
    }

    @Test
    void hibernateSessionJpaEntityManagerStatelessAndSharedPoolOnH2() throws Exception {
        try (DatabaseService db = DatabaseService.of("jdbc:h2:mem:hibernate_h2_test;DB_CLOSE_DELAY=-1", "sa", "")) {
            try (HibernateTemplate hibernate = HibernateSupport.builder(db)
                    .addEntity(BookEntity.class)
                    .ddlAuto("create-drop")
                    .build()) {

                // 1. Hibernate Session 트랜잭션 저장
                hibernate.inTransactionVoid(session -> {
                    session.persist(new BookEntity(1L, "Effective Java", 45000));
                    session.persist(new BookEntity(2L, "Java Concurrency", 50000));
                });

                // 2. DatabaseService와 동일 HikariCP 풀 공유 확인
                assertEquals(2, db.scalar("SELECT COUNT(*) FROM books", Integer.class));

                // 3. 트랜잭션 예외 시 롤백 확인
                assertThrows(IllegalStateException.class, () ->
                        hibernate.inTransactionVoid(session -> {
                            session.persist(new BookEntity(3L, "Rolled Back Book", 1000));
                            throw new IllegalStateException("강제 롤백");
                        }));
                assertEquals(2, db.scalar("SELECT COUNT(*) FROM books", Integer.class));

                // 4. 표준 JPA EntityManager 트랜잭션 업데이트
                hibernate.inEntityManagerTransaction(em -> {
                    BookEntity b = em.find(BookEntity.class, 1L);
                    b.setPrice(48000);
                    return b;
                });

                // 5. StatelessSession 대량 삽입 + 가상 스레드 비동기 조회
                hibernate.inStatelessTransaction(ss -> {
                    ss.insert(new BookEntity(3L, "Clean Code", 38000));
                    return null;
                });

                List<BookEntity> books = hibernate.inSessionAsync(session ->
                        session.createQuery("from BookEntity order by id", BookEntity.class).getResultList()
                ).join();
                assertEquals(3, books.size());
                assertEquals(48000, books.get(0).getPrice());
                assertEquals("Clean Code", books.get(2).getTitle());
            }

            // HibernateTemplate 종료 후에도 원본 DatabaseService 풀은 계속 사용 가능
            assertTrue(db.testConnection());
        }
    }

    @Test
    void hibernateAutoConfiguresSqliteDialect() throws Exception {
        try (DatabaseService sqlite = DatabaseService.of(
                DatabaseConfig.builder(DatabaseType.SQLITE).database(":memory:").build())) {
            try (HibernateTemplate hibernate = HibernateSupport.builder(sqlite)
                    .addEntity(BookEntity.class)
                    .ddlAuto("create")
                    .build()) {

                hibernate.inTransactionVoid(session -> session.persist(new BookEntity(10L, "SQLite Guide", 25000)));

                BookEntity found = hibernate.inSession(session -> session.find(BookEntity.class, 10L));
                assertNotNull(found);
                assertEquals("SQLite Guide", found.getTitle());
                assertEquals(25000, sqlite.scalar("SELECT price FROM books WHERE id = :id", Integer.class, java.util.Map.of("id", 10L)));
            }
        }
    }
}
