package com.dbmodule.orm.hibernate;

import com.dbmodule.DatabaseService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.StatelessSession;
import org.hibernate.Transaction;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Hibernate {@link Session} / {@link StatelessSession} 및 JPA {@link EntityManager}의
 * 생명주기, 트랜잭션(commit/rollback), 가상 스레드 비동기 실행을 자동 관리하는 템플릿.
 */
public final class HibernateTemplate implements AutoCloseable {

    private final DatabaseService databaseService;
    private final SessionFactory sessionFactory;

    public HibernateTemplate(DatabaseService databaseService, SessionFactory sessionFactory) {
        this.databaseService = Objects.requireNonNull(databaseService, "databaseService는 null일 수 없습니다.");
        this.sessionFactory = Objects.requireNonNull(sessionFactory, "sessionFactory는 null일 수 없습니다.");
    }

    public SessionFactory sessionFactory() {
        return sessionFactory;
    }

    /** 표준 JPA EntityManagerFactory 뷰 반환 */
    public EntityManagerFactory entityManagerFactory() {
        return sessionFactory;
    }

    public DatabaseService databaseService() {
        return databaseService;
    }

    // region === Hibernate Session API ===

    /** 읽기/조회용 Session 실행 */
    public <R> R inSession(Function<Session, R> action) {
        Objects.requireNonNull(action);
        try (Session session = sessionFactory.openSession()) {
            return action.apply(session);
        }
    }

    /** 트랜잭션이 자동 관리되는 Session 실행 (commit / 예외 시 자동 rollback) */
    public <R> R inTransaction(Function<Session, R> action) {
        Objects.requireNonNull(action);
        try (Session session = sessionFactory.openSession()) {
            Transaction tx = session.beginTransaction();
            try {
                R result = action.apply(session);
                tx.commit();
                return result;
            } catch (Throwable e) {
                if (tx.isActive()) {
                    tx.rollback();
                }
                throw e;
            }
        }
    }

    public void inTransactionVoid(Consumer<Session> action) {
        inTransaction(session -> {
            action.accept(session);
            return null;
        });
    }

    /** 대량 처리용 StatelessSession 트랜잭션 실행 */
    public <R> R inStatelessTransaction(Function<StatelessSession, R> action) {
        Objects.requireNonNull(action);
        try (StatelessSession session = sessionFactory.openStatelessSession()) {
            Transaction tx = session.beginTransaction();
            try {
                R result = action.apply(session);
                tx.commit();
                return result;
            } catch (Throwable e) {
                if (tx.isActive()) {
                    tx.rollback();
                }
                throw e;
            }
        }
    }

    // endregion

    // region === 표준 JPA EntityManager API ===

    public <R> R inEntityManager(Function<EntityManager, R> action) {
        Objects.requireNonNull(action);
        try (EntityManager em = sessionFactory.createEntityManager()) {
            return action.apply(em);
        }
    }

    public <R> R inEntityManagerTransaction(Function<EntityManager, R> action) {
        Objects.requireNonNull(action);
        try (EntityManager em = sessionFactory.createEntityManager()) {
            EntityTransaction tx = em.getTransaction();
            tx.begin();
            try {
                R result = action.apply(em);
                tx.commit();
                return result;
            } catch (Throwable e) {
                if (tx.isActive()) {
                    tx.rollback();
                }
                throw e;
            }
        }
    }

    // endregion

    // region === Virtual Threads 비동기 실행 ===

    public <R> CompletableFuture<R> inSessionAsync(Function<Session, R> action) {
        return CompletableFuture.supplyAsync(() -> inSession(action), DatabaseService.virtualExecutor());
    }

    public <R> CompletableFuture<R> inTransactionAsync(Function<Session, R> action) {
        return CompletableFuture.supplyAsync(() -> inTransaction(action), DatabaseService.virtualExecutor());
    }

    // endregion

    @Override
    public void close() {
        if (!sessionFactory.isClosed()) {
            sessionFactory.close();
        }
    }
}
