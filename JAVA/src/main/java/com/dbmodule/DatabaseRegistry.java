package com.dbmodule;

import com.dbmodule.nosql.mongodb.MongoConfig;
import com.dbmodule.nosql.mongodb.MongoService;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 다중 RDBMS(Oracle, MySQL, MariaDB, MSSQL, PostgreSQL, SQLite, H2)와
 * NoSQL(MongoDB)을 논리적 이름으로 통합 등록·조회·헬스체크·일괄 종료하는 레지스트리.
 */
public final class DatabaseRegistry implements AutoCloseable {

    private final ConcurrentHashMap<String, DatabaseService> services = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, MongoService> mongoServices = new ConcurrentHashMap<>();

    // region === RDBMS 등록·조회 ===

    public DatabaseRegistry register(String name, DatabaseConfig config) {
        validateName(name);
        Objects.requireNonNull(config, "config는 null일 수 없습니다.");
        return register(name, DatabaseService.of(config));
    }

    public DatabaseRegistry register(String name, String jdbcUrl, String username, String password) {
        return register(name, DatabaseConfig.of(jdbcUrl, username, password));
    }

    public DatabaseRegistry register(String name, DatabaseService service) {
        validateName(name);
        Objects.requireNonNull(service, "service는 null일 수 없습니다.");
        DatabaseService previous = services.put(name, service);
        if (previous != null && previous != service) {
            previous.close();
        }
        return this;
    }

    public DatabaseService get(String name) {
        DatabaseService service = services.get(name);
        if (service == null) {
            throw new IllegalArgumentException("등록되지 않은 RDBMS 이름입니다: " + name);
        }
        return service;
    }

    public Optional<DatabaseService> find(String name) {
        return Optional.ofNullable(services.get(name));
    }

    public boolean contains(String name) {
        return services.containsKey(name);
    }

    public Set<String> names() {
        return Collections.unmodifiableSet(services.keySet());
    }

    public boolean remove(String name) {
        DatabaseService removed = services.remove(name);
        if (removed != null) {
            removed.close();
            return true;
        }
        return false;
    }

    // endregion

    // region === MongoDB 등록·조회 ===

    public DatabaseRegistry registerMongo(String name, MongoConfig config) {
        validateName(name);
        Objects.requireNonNull(config, "config는 null일 수 없습니다.");
        return registerMongo(name, MongoService.of(config));
    }

    public DatabaseRegistry registerMongo(String name, String uri) {
        return registerMongo(name, MongoConfig.of(uri));
    }

    public DatabaseRegistry registerMongo(String name, String uri, String database) {
        return registerMongo(name, MongoConfig.of(uri, database));
    }

    public DatabaseRegistry registerMongo(String name, MongoService service) {
        validateName(name);
        Objects.requireNonNull(service, "service는 null일 수 없습니다.");
        MongoService previous = mongoServices.put(name, service);
        if (previous != null && previous != service) {
            previous.close();
        }
        return this;
    }

    public MongoService getMongo(String name) {
        MongoService service = mongoServices.get(name);
        if (service == null) {
            throw new IllegalArgumentException("등록되지 않은 MongoDB 이름입니다: " + name);
        }
        return service;
    }

    public Optional<MongoService> findMongo(String name) {
        return Optional.ofNullable(mongoServices.get(name));
    }

    public boolean containsMongo(String name) {
        return mongoServices.containsKey(name);
    }

    public Set<String> mongoNames() {
        return Collections.unmodifiableSet(mongoServices.keySet());
    }

    public boolean removeMongo(String name) {
        MongoService removed = mongoServices.remove(name);
        if (removed != null) {
            removed.close();
            return true;
        }
        return false;
    }

    // endregion

    // region === 통합 헬스 체크 & 일괄 종료 ===

    /**
     * 등록된 모든 RDBMS 및 MongoDB 연결 상태를 가상 스레드로 병렬 점검합니다.
     */
    public Map<String, Boolean> healthCheckAll() {
        var futures = new LinkedHashMap<String, CompletableFuture<Boolean>>();
        for (Map.Entry<String, DatabaseService> entry : services.entrySet()) {
            futures.put(entry.getKey(), entry.getValue().testConnectionAsync());
        }
        for (Map.Entry<String, MongoService> entry : mongoServices.entrySet()) {
            String key = futures.containsKey(entry.getKey()) ? "mongo:" + entry.getKey() : entry.getKey();
            futures.put(key, entry.getValue().testConnectionAsync());
        }
        var results = new LinkedHashMap<String, Boolean>(futures.size() * 2);
        for (Map.Entry<String, CompletableFuture<Boolean>> entry : futures.entrySet()) {
            results.put(entry.getKey(), entry.getValue().join());
        }
        return Collections.unmodifiableMap(results);
    }

    /**
     * 등록된 MongoDB 연결 상태만 가상 스레드로 병렬 점검합니다.
     */
    public Map<String, Boolean> healthCheckMongoAll() {
        var futures = new LinkedHashMap<String, CompletableFuture<Boolean>>();
        for (Map.Entry<String, MongoService> entry : mongoServices.entrySet()) {
            futures.put(entry.getKey(), entry.getValue().testConnectionAsync());
        }
        var results = new LinkedHashMap<String, Boolean>(futures.size() * 2);
        for (Map.Entry<String, CompletableFuture<Boolean>> entry : futures.entrySet()) {
            results.put(entry.getKey(), entry.getValue().join());
        }
        return Collections.unmodifiableMap(results);
    }

    @Override
    public void close() {
        for (String name : Set.copyOf(services.keySet())) {
            DatabaseService svc = services.remove(name);
            if (svc != null) {
                svc.close();
            }
        }
        for (String name : Set.copyOf(mongoServices.keySet())) {
            MongoService svc = mongoServices.remove(name);
            if (svc != null) {
                svc.close();
            }
        }
    }

    // endregion

    private static void validateName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("데이터베이스 등록 이름은 비어 있을 수 없습니다.");
        }
    }
}
