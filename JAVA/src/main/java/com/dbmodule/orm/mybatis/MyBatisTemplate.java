package com.dbmodule.orm.mybatis;

import com.dbmodule.DatabaseService;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * MyBatis {@link SqlSession} 생명주기와 트랜잭션(commit/rollback), 가상 스레드 비동기 실행을
 * 자동 관리해 주는 경량 템플릿.
 */
public final class MyBatisTemplate {

    private final DatabaseService databaseService;
    private final SqlSessionFactory sqlSessionFactory;

    public MyBatisTemplate(DatabaseService databaseService, SqlSessionFactory sqlSessionFactory) {
        this.databaseService = Objects.requireNonNull(databaseService, "databaseService는 null일 수 없습니다.");
        this.sqlSessionFactory = Objects.requireNonNull(sqlSessionFactory, "sqlSessionFactory는 null일 수 없습니다.");
    }

    public SqlSessionFactory sqlSessionFactory() {
        return sqlSessionFactory;
    }

    public DatabaseService databaseService() {
        return databaseService;
    }

    /** 자동 커밋 세션으로 매퍼 단건 작업 실행 (조회 등에 적합) */
    public <M, R> R withMapper(Class<M> mapperType, Function<M, R> action) {
        Objects.requireNonNull(mapperType);
        Objects.requireNonNull(action);
        try (SqlSession session = sqlSessionFactory.openSession(true)) {
            return action.apply(session.getMapper(mapperType));
        }
    }

    public <M> void withMapperVoid(Class<M> mapperType, Consumer<M> action) {
        withMapper(mapperType, mapper -> {
            action.accept(mapper);
            return null;
        });
    }

    /** 트랜잭션 세션으로 매퍼 작업 실행 (정상 완료 시 commit, 예외 발생 시 자동 rollback) */
    public <M, R> R inTransaction(Class<M> mapperType, Function<M, R> action) {
        Objects.requireNonNull(mapperType);
        Objects.requireNonNull(action);
        return inSession(session -> action.apply(session.getMapper(mapperType)));
    }

    public <M> void inTransactionVoid(Class<M> mapperType, Consumer<M> action) {
        inTransaction(mapperType, mapper -> {
            action.accept(mapper);
            return null;
        });
    }

    /** 트랜잭션 내 여러 매퍼를 함께 실행 */
    public <R> R inSession(Function<SqlSession, R> action) {
        Objects.requireNonNull(action);
        try (SqlSession session = sqlSessionFactory.openSession(false)) {
            try {
                R result = action.apply(session);
                session.commit();
                return result;
            } catch (Throwable e) {
                session.rollback();
                throw e;
            }
        }
    }

    public void inSessionVoid(Consumer<SqlSession> action) {
        inSession(session -> {
            action.accept(session);
            return null;
        });
    }

    /** MyBatis ExecutorType.BATCH 모드로 대량 배치 트랜잭션 실행 */
    public <R> R inBatchTransaction(Function<SqlSession, R> action) {
        Objects.requireNonNull(action);
        try (SqlSession session = sqlSessionFactory.openSession(ExecutorType.BATCH, false)) {
            try {
                R result = action.apply(session);
                session.flushStatements();
                session.commit();
                return result;
            } catch (Throwable e) {
                session.rollback();
                throw e;
            }
        }
    }

    public void inBatchTransactionVoid(Consumer<SqlSession> action) {
        inBatchTransaction(session -> {
            action.accept(session);
            return null;
        });
    }

    // region === Virtual Threads 비동기 실행 ===

    public <M, R> CompletableFuture<R> withMapperAsync(Class<M> mapperType, Function<M, R> action) {
        return CompletableFuture.supplyAsync(() -> withMapper(mapperType, action), DatabaseService.virtualExecutor());
    }

    public <M, R> CompletableFuture<R> inTransactionAsync(Class<M> mapperType, Function<M, R> action) {
        return CompletableFuture.supplyAsync(() -> inTransaction(mapperType, action), DatabaseService.virtualExecutor());
    }

    public <R> CompletableFuture<R> inSessionAsync(Function<SqlSession, R> action) {
        return CompletableFuture.supplyAsync(() -> inSession(action), DatabaseService.virtualExecutor());
    }

    // endregion
}
