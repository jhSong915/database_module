package com.dbmodule;

import com.dbmodule.dialect.DatabaseDialect;
import com.zaxxer.hikari.HikariDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

/**
 * 다중 RDBMS 통합 데이터베이스 서비스 (JDK 21+ 전용)
 * <p>
 * 지원 DB: MSSQL, Oracle, MySQL, MariaDB, PostgreSQL, SQLite, H2
 * <ul>
 *   <li>HikariCP 커넥션 풀 내장 지원 + 외부 DataSource 주입 및 순수 DriverManager 모드 지원</li>
 *   <li>JDK 21 Virtual Threads(가상 스레드) 기반 비동기 Non-blocking I/O</li>
 *   <li>Named Parameter(@name, :name) 파싱 및 Java 21 Record/POJO 양방향 자동 매핑</li>
 *   <li>DB 방언별 페이징, 다중 ResultSet, 대량 고속 삽입(Bulk Insert) 및 병합(Bulk Merge)</li>
 * </ul>
 */
public class DatabaseService implements AutoCloseable {

    // JDK 21 가상 스레드 실행기 (I/O 바운드 DB 작업 최적화)
    private static final ExecutorService VIRTUAL_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private final DatabaseType databaseType;
    private final DatabaseDialect dialect;
    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final DataSource dataSource;
    private final boolean ownsDataSource;
    private final int defaultTimeoutSeconds;
    private final int defaultBatchSize;

    private volatile BiConsumer<String, List<Object>> onExecuting;

    public DatabaseService(DatabaseConfig config) {
        Objects.requireNonNull(config, "config는 null일 수 없습니다.");
        this.databaseType = config.type();
        this.dialect = DatabaseDialect.of(config.type());
        this.jdbcUrl = config.jdbcUrl();
        this.username = config.username();
        this.password = config.password();
        this.defaultTimeoutSeconds = config.defaultQueryTimeoutSeconds();
        this.defaultBatchSize = config.defaultBatchSize();

        if (config.usePool()) {
            this.dataSource = new HikariDataSource(config.toHikariConfig());
            this.ownsDataSource = true;
        } else {
            this.dataSource = null;
            this.ownsDataSource = false;
        }
    }

    public DatabaseService(DataSource dataSource, DatabaseType databaseType) {
        this(dataSource, databaseType, null, 30, 1000);
    }

    public DatabaseService(
            DataSource dataSource,
            DatabaseType databaseType,
            String jdbcUrl,
            int defaultTimeoutSeconds,
            int defaultBatchSize
    ) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource는 null일 수 없습니다.");
        this.databaseType = Objects.requireNonNull(databaseType, "databaseType은 null일 수 없습니다.");
        this.dialect = DatabaseDialect.of(databaseType);
        this.jdbcUrl = jdbcUrl;
        this.username = null;
        this.password = null;
        this.ownsDataSource = false;
        this.defaultTimeoutSeconds = defaultTimeoutSeconds;
        this.defaultBatchSize = defaultBatchSize;
    }

    // region === 정적 팩토리 ===

    public static DatabaseService of(String jdbcUrl) {
        return new DatabaseService(DatabaseConfig.of(jdbcUrl));
    }

    public static DatabaseService of(String jdbcUrl, String username, String password) {
        return new DatabaseService(DatabaseConfig.of(jdbcUrl, username, password));
    }

    public static DatabaseService of(DatabaseConfig config) {
        return new DatabaseService(config);
    }

    public static DatabaseService of(DataSource dataSource, DatabaseType type) {
        return new DatabaseService(dataSource, type);
    }

    /**
     * 외부 DataSource의 Connection 메타데이터에서 DatabaseType을 자동 감지하여 생성합니다.
     */
    public static DatabaseService of(DataSource dataSource) throws SQLException {
        Objects.requireNonNull(dataSource, "dataSource는 null일 수 없습니다.");
        try (Connection conn = dataSource.getConnection()) {
            String url = conn.getMetaData().getURL();
            DatabaseType detected = DatabaseType.detectFromUrl(url);
            return new DatabaseService(dataSource, detected, url, 30, 1000);
        }
    }

    // endregion

    // region === 메타데이터 및 설정 ===

    public DatabaseType getDatabaseType() {
        return databaseType;
    }

    public DatabaseDialect getDialect() {
        return dialect;
    }

    public DataSource getDataSource() {
        return dataSource;
    }

    /**
     * MyBatis, Hibernate(JPA), Spring JDBC 등 DataSource를 요구하는 외부 프레임워크 연동용.
     * HikariCP 또는 외부 DataSource가 있으면 그대로 반환하고, 순수 DriverManager 모드면
     * 경량 DataSource 어댑터를 반환합니다.
     */
    public DataSource asDataSource() {
        if (dataSource != null) {
            return dataSource;
        }
        return new DriverManagerDataSource(jdbcUrl, username, password);
    }

    public int getDefaultBatchSize() {
        return defaultBatchSize;
    }

    public static ExecutorService virtualExecutor() {
        return VIRTUAL_EXECUTOR;
    }

    public String getJdbcUrl() {
        return jdbcUrl;
    }

    public void setOnExecuting(BiConsumer<String, List<Object>> onExecuting) {
        this.onExecuting = onExecuting;
    }

    /**
     * 현재 DB 연결의 정상 동작 여부를 각 DB의 검증 쿼리로 확인합니다.
     */
    public boolean testConnection() {
        try (Connection conn = openConnection();
             Statement stmt = conn.createStatement()) {
            stmt.setQueryTimeout(5);
            stmt.execute(databaseType.validationQuery());
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    public CompletableFuture<Boolean> testConnectionAsync() {
        return CompletableFuture.supplyAsync(this::testConnection, VIRTUAL_EXECUTOR);
    }

    protected Connection openConnection() throws SQLException {
        if (dataSource != null) {
            return dataSource.getConnection();
        }
        if (username != null && password != null) {
            return DriverManager.getConnection(jdbcUrl, username, password);
        }
        return DriverManager.getConnection(jdbcUrl);
    }

    private TransactionSession newSession(Connection conn) {
        return new TransactionSession(conn, dialect, jdbcUrl, defaultTimeoutSeconds, defaultBatchSize, onExecuting);
    }

    // endregion

    // region === 1. SELECT 조회 (Map / Record·POJO / 람다 / 다중 ResultSet / 페이징 / Scalar) ===

    public List<Map<String, Object>> query(String sql) throws SQLException {
        return query(sql, null, defaultTimeoutSeconds);
    }

    public List<Map<String, Object>> query(String sql, Object param) throws SQLException {
        return query(sql, param, defaultTimeoutSeconds);
    }

    public List<Map<String, Object>> query(String sql, Object param, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).query(sql, param, timeoutSeconds);
        }
    }

    public CompletableFuture<List<Map<String, Object>>> queryAsync(String sql, Object param) {
        return queryAsync(sql, param, defaultTimeoutSeconds);
    }

    public CompletableFuture<List<Map<String, Object>>> queryAsync(String sql, Object param, int timeoutSeconds) {
        return supplyAsync(() -> query(sql, param, timeoutSeconds));
    }

    public <T> List<T> queryForList(String sql, Class<T> targetType) throws SQLException {
        return queryForList(sql, targetType, null, defaultTimeoutSeconds);
    }

    public <T> List<T> queryForList(String sql, Class<T> targetType, Object param) throws SQLException {
        return queryForList(sql, targetType, param, defaultTimeoutSeconds);
    }

    public <T> List<T> queryForList(String sql, Class<T> targetType, Object param, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).queryForList(sql, targetType, param, timeoutSeconds);
        }
    }

    public <T> CompletableFuture<List<T>> queryForListAsync(String sql, Class<T> targetType, Object param) {
        return queryForListAsync(sql, targetType, param, defaultTimeoutSeconds);
    }

    public <T> CompletableFuture<List<T>> queryForListAsync(String sql, Class<T> targetType, Object param, int timeoutSeconds) {
        return supplyAsync(() -> queryForList(sql, targetType, param, timeoutSeconds));
    }

    public <T> Optional<T> queryForObject(String sql, Class<T> targetType, Object param) throws SQLException {
        return queryForObject(sql, targetType, param, defaultTimeoutSeconds);
    }

    public <T> Optional<T> queryForObject(String sql, Class<T> targetType, Object param, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).queryForObject(sql, targetType, param, timeoutSeconds);
        }
    }

    public <T> CompletableFuture<Optional<T>> queryForObjectAsync(String sql, Class<T> targetType, Object param) {
        return queryForObjectAsync(sql, targetType, param, defaultTimeoutSeconds);
    }

    public <T> CompletableFuture<Optional<T>> queryForObjectAsync(String sql, Class<T> targetType, Object param, int timeoutSeconds) {
        return supplyAsync(() -> queryForObject(sql, targetType, param, timeoutSeconds));
    }

    public <T> List<T> queryMap(String sql, SqlFunction<ResultSet, T> mapper, Object param) throws SQLException {
        return queryMap(sql, mapper, param, defaultTimeoutSeconds);
    }

    public <T> List<T> queryMap(String sql, SqlFunction<ResultSet, T> mapper, Object param, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).queryMap(sql, mapper, param, timeoutSeconds);
        }
    }

    public <T> CompletableFuture<List<T>> queryMapAsync(String sql, SqlFunction<ResultSet, T> mapper, Object param) {
        return queryMapAsync(sql, mapper, param, defaultTimeoutSeconds);
    }

    public <T> CompletableFuture<List<T>> queryMapAsync(String sql, SqlFunction<ResultSet, T> mapper, Object param, int timeoutSeconds) {
        return supplyAsync(() -> queryMap(sql, mapper, param, timeoutSeconds));
    }

    public List<Map<String, Object>> queryPage(String sql, Object param, long offset, int limit) throws SQLException {
        return queryPage(sql, param, offset, limit, defaultTimeoutSeconds);
    }

    public List<Map<String, Object>> queryPage(String sql, Object param, long offset, int limit, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).queryPage(sql, param, offset, limit, timeoutSeconds);
        }
    }

    public <T> List<T> queryPageForList(String sql, Class<T> targetType, Object param, long offset, int limit) throws SQLException {
        return queryPageForList(sql, targetType, param, offset, limit, defaultTimeoutSeconds);
    }

    public <T> List<T> queryPageForList(String sql, Class<T> targetType, Object param, long offset, int limit, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).queryPageForList(sql, targetType, param, offset, limit, timeoutSeconds);
        }
    }

    public <T> CompletableFuture<List<T>> queryPageForListAsync(String sql, Class<T> targetType, Object param, long offset, int limit) {
        return supplyAsync(() -> queryPageForList(sql, targetType, param, offset, limit, defaultTimeoutSeconds));
    }

    public Map<String, List<Map<String, Object>>> queryMultiple(String multiSql, String[] tableNames, Object param) throws SQLException {
        return queryMultiple(multiSql, tableNames, param, defaultTimeoutSeconds);
    }

    public Map<String, List<Map<String, Object>>> queryMultiple(String multiSql, String[] tableNames, Object param, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).queryMultiple(multiSql, tableNames, param, timeoutSeconds);
        }
    }

    public CompletableFuture<Map<String, List<Map<String, Object>>>> queryMultipleAsync(String multiSql, String[] tableNames, Object param) {
        return queryMultipleAsync(multiSql, tableNames, param, defaultTimeoutSeconds);
    }

    public CompletableFuture<Map<String, List<Map<String, Object>>>> queryMultipleAsync(String multiSql, String[] tableNames, Object param, int timeoutSeconds) {
        return supplyAsync(() -> queryMultiple(multiSql, tableNames, param, timeoutSeconds));
    }

    public <T> T scalar(String sql, Class<T> clazz) throws SQLException {
        return scalar(sql, clazz, null, defaultTimeoutSeconds);
    }

    public <T> T scalar(String sql, Class<T> clazz, Object param) throws SQLException {
        return scalar(sql, clazz, param, defaultTimeoutSeconds);
    }

    public <T> T scalar(String sql, Class<T> clazz, Object param, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).scalar(sql, clazz, param, timeoutSeconds);
        }
    }

    public <T> CompletableFuture<T> scalarAsync(String sql, Class<T> clazz, Object param) {
        return scalarAsync(sql, clazz, param, defaultTimeoutSeconds);
    }

    public <T> CompletableFuture<T> scalarAsync(String sql, Class<T> clazz, Object param, int timeoutSeconds) {
        return supplyAsync(() -> scalar(sql, clazz, param, timeoutSeconds));
    }

    // endregion

    // region === 2. CUD & BATCH ===

    public int execute(String sql) throws SQLException {
        return execute(sql, null, defaultTimeoutSeconds);
    }

    public int execute(String sql, Object param) throws SQLException {
        return execute(sql, param, defaultTimeoutSeconds);
    }

    public int execute(String sql, Object param, int timeoutSeconds) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).execute(sql, param, timeoutSeconds);
        }
    }

    public CompletableFuture<Integer> executeAsync(String sql, Object param) {
        return executeAsync(sql, param, defaultTimeoutSeconds);
    }

    public CompletableFuture<Integer> executeAsync(String sql, Object param, int timeoutSeconds) {
        return supplyAsync(() -> execute(sql, param, timeoutSeconds));
    }

    public <T> T executeAndReturnKey(String sql, Class<T> keyType, Object param) throws SQLException {
        return executeAndReturnKey(sql, null, keyType, param, defaultTimeoutSeconds);
    }

    public <T> T executeAndReturnKey(
            String sql,
            String keyColumnName,
            Class<T> keyType,
            Object param,
            int timeoutSeconds
    ) throws SQLException {
        try (Connection conn = openConnection()) {
            return newSession(conn).executeAndReturnKey(sql, keyColumnName, keyType, param, timeoutSeconds);
        }
    }

    public int[] executeBatch(String sql, List<?> params) throws SQLException {
        return executeBatch(sql, params, defaultBatchSize, defaultTimeoutSeconds);
    }

    public int[] executeBatch(String sql, List<?> params, int batchSize, int timeoutSeconds) throws SQLException {
        return inTransaction(tx -> tx.executeBatch(sql, params, batchSize, timeoutSeconds));
    }

    public CompletableFuture<int[]> executeBatchAsync(String sql, List<?> params) {
        return supplyAsync(() -> executeBatch(sql, params, defaultBatchSize, defaultTimeoutSeconds));
    }

    // endregion

    // region === 3. 트랜잭션 ===

    public <T> T inTransaction(SqlFunction<TransactionSession, T> work) throws SQLException {
        return inTransaction(work, -1);
    }

    public <T> T inTransaction(SqlFunction<TransactionSession, T> work, int isolationLevel) throws SQLException {
        Objects.requireNonNull(work, "work는 null일 수 없습니다.");
        try (Connection conn = openConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            int originalIsolation = conn.getTransactionIsolation();
            conn.setAutoCommit(false);
            if (isolationLevel > 0 && isolationLevel != originalIsolation) {
                conn.setTransactionIsolation(isolationLevel);
            }
            try {
                T result = work.apply(newSession(conn));
                conn.commit();
                return result;
            } catch (Throwable e) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    e.addSuppressed(rollbackEx);
                }
                if (e instanceof SQLException sqle) {
                    throw sqle;
                }
                if (e instanceof RuntimeException re) {
                    throw re;
                }
                if (e instanceof Error err) {
                    throw err;
                }
                throw new SQLException("트랜잭션 실행 중 오류가 발생했습니다.", e);
            } finally {
                try {
                    if (isolationLevel > 0 && isolationLevel != originalIsolation) {
                        conn.setTransactionIsolation(originalIsolation);
                    }
                    conn.setAutoCommit(originalAutoCommit);
                } catch (SQLException ignored) {
                }
            }
        }
    }

    public void inTransactionVoid(SqlConsumer<TransactionSession> work) throws SQLException {
        inTransactionVoid(work, -1);
    }

    public void inTransactionVoid(SqlConsumer<TransactionSession> work, int isolationLevel) throws SQLException {
        Objects.requireNonNull(work, "work는 null일 수 없습니다.");
        inTransaction(tx -> {
            work.accept(tx);
            return null;
        }, isolationLevel);
    }

    public <T> CompletableFuture<T> inTransactionAsync(SqlFunction<TransactionSession, T> work) {
        return inTransactionAsync(work, -1);
    }

    public <T> CompletableFuture<T> inTransactionAsync(SqlFunction<TransactionSession, T> work, int isolationLevel) {
        return supplyAsync(() -> inTransaction(work, isolationLevel));
    }

    /** raw Connection 기반 트랜잭션 래퍼 (기존 SqlServerService 호환) */
    public void executeInTransaction(SqlConsumer<Connection> work, int isolationLevel) throws Exception {
        Objects.requireNonNull(work, "work는 null일 수 없습니다.");
        inTransactionVoid(tx -> work.accept(tx.connection()), isolationLevel);
    }

    public CompletableFuture<Void> executeInTransactionAsync(SqlConsumer<Connection> work, int isolationLevel) {
        return CompletableFuture.runAsync(() -> {
            try {
                executeInTransaction(work, isolationLevel);
            } catch (Exception e) {
                throw new DatabaseException(e);
            }
        }, VIRTUAL_EXECUTOR);
    }

    // endregion

    // region === 4. 대량 고속 처리 (Bulk Insert & Bulk Merge — 7개 DB 통합 지원) ===

    public void bulkInsert(String destinationTable, ResultSet sourceRs, int batchSize, int timeoutSeconds) throws SQLException {
        inTransactionVoid(tx -> tx.bulkInsert(destinationTable, sourceRs, batchSize, timeoutSeconds));
    }

    public void bulkInsert(String destinationTable, List<?> items) throws SQLException {
        bulkInsert(destinationTable, items, defaultBatchSize, defaultTimeoutSeconds);
    }

    public void bulkInsert(String destinationTable, List<?> items, int batchSize, int timeoutSeconds) throws SQLException {
        inTransactionVoid(tx -> tx.bulkInsert(destinationTable, items, batchSize, timeoutSeconds));
    }

    public CompletableFuture<Void> bulkInsertAsync(String destinationTable, List<?> items) {
        return runAsync(() -> bulkInsert(destinationTable, items, defaultBatchSize, defaultTimeoutSeconds));
    }

    public void bulkMerge(
            String targetTable,
            ResultSet sourceRs,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int timeoutSeconds
    ) throws SQLException {
        bulkMerge(targetTable, sourceRs, keyColumns, updateColumns, insertColumns, defaultBatchSize, timeoutSeconds);
    }

    public void bulkMerge(
            String targetTable,
            ResultSet sourceRs,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        inTransactionVoid(tx -> tx.bulkMerge(targetTable, sourceRs, keyColumns, updateColumns, insertColumns, batchSize, timeoutSeconds));
    }

    public void bulkMerge(
            String targetTable,
            List<?> items,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns
    ) throws SQLException {
        bulkMerge(targetTable, items, keyColumns, updateColumns, insertColumns, defaultBatchSize, defaultTimeoutSeconds);
    }

    public void bulkMerge(
            String targetTable,
            List<?> items,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns,
            int batchSize,
            int timeoutSeconds
    ) throws SQLException {
        inTransactionVoid(tx -> tx.bulkMerge(targetTable, items, keyColumns, updateColumns, insertColumns, batchSize, timeoutSeconds));
    }

    public CompletableFuture<Void> bulkMergeAsync(
            String targetTable,
            List<?> items,
            String[] keyColumns,
            String[] updateColumns,
            String[] insertColumns
    ) {
        return runAsync(() -> bulkMerge(targetTable, items, keyColumns, updateColumns, insertColumns, defaultBatchSize, defaultTimeoutSeconds));
    }

    // endregion

    // region === 비동기 헬퍼 & 리소스 종료 ===

    @FunctionalInterface
    private interface SqlSupplier<T> {
        T get() throws SQLException;
    }

    @FunctionalInterface
    private interface SqlRunnable {
        void run() throws SQLException;
    }

    private <T> CompletableFuture<T> supplyAsync(SqlSupplier<T> supplier) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return supplier.get();
            } catch (SQLException e) {
                throw new DatabaseException(e);
            }
        }, VIRTUAL_EXECUTOR);
    }

    private CompletableFuture<Void> runAsync(SqlRunnable runnable) {
        return CompletableFuture.runAsync(() -> {
            try {
                runnable.run();
            } catch (SQLException e) {
                throw new DatabaseException(e);
            }
        }, VIRTUAL_EXECUTOR);
    }

    @Override
    public void close() {
        if (ownsDataSource && dataSource instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }

    // endregion
}
