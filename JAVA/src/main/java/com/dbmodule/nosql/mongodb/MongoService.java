package com.dbmodule.nosql.mongodb;

import com.dbmodule.DatabaseException;
import com.dbmodule.DatabaseService;
import com.dbmodule.SqlFunction;
import com.mongodb.bulk.BulkWriteResult;
import com.mongodb.client.ClientSession;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.BulkWriteOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.WriteModel;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.InsertManyResult;
import com.mongodb.client.result.InsertOneResult;
import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * MongoDB 통합 데이터베이스 서비스 (JDK 21+ Virtual Threads 비동기 지원).
 * <p>
 * - CRUD, 페이징/정렬, 집계 파이프라인, 고속 Bulk Upsert, ReplicaSet 트랜잭션 지원
 * - Java 21 Record / POJO / Map ↔ {@link Document} 자동 매핑
 * - Spring Data MongoDB({@code MongoTemplate})와 동일 {@link MongoClient} 커넥션 풀 공유 가능
 */
public class MongoService implements AutoCloseable {

    private final MongoClient mongoClient;
    private final String databaseName;
    private final boolean ownsClient;

    public MongoService(MongoConfig config) {
        Objects.requireNonNull(config, "config는 null일 수 없습니다.");
        this.mongoClient = MongoClients.create(config.toMongoClientSettings());
        this.databaseName = config.database();
        this.ownsClient = true;
    }

    public MongoService(MongoClient mongoClient, String databaseName) {
        this.mongoClient = Objects.requireNonNull(mongoClient, "mongoClient는 null일 수 없습니다.");
        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException("databaseName은 비어 있을 수 없습니다.");
        }
        this.databaseName = databaseName;
        this.ownsClient = false;
    }

    public static MongoService of(MongoConfig config) {
        return new MongoService(config);
    }

    public static MongoService of(String uri) {
        return new MongoService(MongoConfig.of(uri));
    }

    public static MongoService of(String uri, String database) {
        return new MongoService(MongoConfig.of(uri, database));
    }

    public static MongoService of(MongoClient mongoClient, String database) {
        return new MongoService(mongoClient, database);
    }

    public MongoClient mongoClient() {
        return mongoClient;
    }

    public String databaseName() {
        return databaseName;
    }

    public MongoDatabase database() {
        return mongoClient.getDatabase(databaseName);
    }

    public MongoCollection<Document> collection(String collectionName) {
        return database().getCollection(collectionName);
    }

    public <T> MongoCollection<T> collection(String collectionName, Class<T> documentClass) {
        return database().getCollection(collectionName, documentClass);
    }

    // region === 헬스 체크 ===

    /** MongoDB {@code { ping: 1 }} 커맨드로 연결 상태를 확인합니다. */
    public boolean testConnection() {
        try {
            database().runCommand(new Document("ping", 1));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public CompletableFuture<Boolean> testConnectionAsync() {
        return CompletableFuture.supplyAsync(this::testConnection, DatabaseService.virtualExecutor());
    }

    // endregion

    // region === 조회 (FIND / AGGREGATE / COUNT) ===

    public List<Document> find(String collectionName, Bson filter) {
        return find(collectionName, filter, null, 0, 0);
    }

    public List<Document> find(String collectionName, Bson filter, Bson sort, int skip, int limit) {
        FindIterable<Document> iterable = (filter != null)
                ? collection(collectionName).find(filter)
                : collection(collectionName).find();
        if (sort != null) {
            iterable.sort(sort);
        }
        if (skip > 0) {
            iterable.skip(skip);
        }
        if (limit > 0) {
            iterable.limit(limit);
        }
        return iterable.into(new ArrayList<>());
    }

    public <T> List<T> findForList(String collectionName, Bson filter, Class<T> targetType) {
        return findForList(collectionName, filter, null, 0, 0, targetType);
    }

    public <T> List<T> findForList(String collectionName, Bson filter, Bson sort, int skip, int limit, Class<T> targetType) {
        List<Document> docs = find(collectionName, filter, sort, skip, limit);
        var list = new ArrayList<T>(docs.size());
        for (Document doc : docs) {
            list.add(DocumentMapper.fromDocument(doc, targetType));
        }
        return list;
    }

    public Optional<Document> findOne(String collectionName, Bson filter) {
        FindIterable<Document> iterable = (filter != null)
                ? collection(collectionName).find(filter)
                : collection(collectionName).find();
        return Optional.ofNullable(iterable.first());
    }

    public <T> Optional<T> findOne(String collectionName, Bson filter, Class<T> targetType) {
        return findOne(collectionName, filter).map(doc -> DocumentMapper.fromDocument(doc, targetType));
    }

    public long count(String collectionName, Bson filter) {
        return (filter != null)
                ? collection(collectionName).countDocuments(filter)
                : collection(collectionName).countDocuments();
    }

    public List<Document> aggregate(String collectionName, List<? extends Bson> pipeline) {
        return collection(collectionName).aggregate(pipeline).into(new ArrayList<>());
    }

    public CompletableFuture<List<Document>> findAsync(String collectionName, Bson filter, Bson sort, int skip, int limit) {
        return CompletableFuture.supplyAsync(() -> find(collectionName, filter, sort, skip, limit), DatabaseService.virtualExecutor());
    }

    public <T> CompletableFuture<List<T>> findForListAsync(String collectionName, Bson filter, Class<T> targetType) {
        return CompletableFuture.supplyAsync(() -> findForList(collectionName, filter, targetType), DatabaseService.virtualExecutor());
    }

    public CompletableFuture<List<Document>> aggregateAsync(String collectionName, List<? extends Bson> pipeline) {
        return CompletableFuture.supplyAsync(() -> aggregate(collectionName, pipeline), DatabaseService.virtualExecutor());
    }

    // endregion

    // region === CUD & BULK ===

    public InsertOneResult insertOne(String collectionName, Object item) {
        return collection(collectionName).insertOne(DocumentMapper.toDocument(item));
    }

    public InsertManyResult insertMany(String collectionName, List<?> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("insertMany 대상 리스트는 비어 있을 수 없습니다.");
        }
        var docs = new ArrayList<Document>(items.size());
        for (Object item : items) {
            docs.add(DocumentMapper.toDocument(item));
        }
        return collection(collectionName).insertMany(docs);
    }

    public UpdateResult updateOne(String collectionName, Bson filter, Bson update) {
        return collection(collectionName).updateOne(filter, update);
    }

    public UpdateResult updateMany(String collectionName, Bson filter, Bson update) {
        return collection(collectionName).updateMany(filter, update);
    }

    public UpdateResult replaceOne(String collectionName, Bson filter, Object replacement, boolean upsert) {
        return collection(collectionName).replaceOne(
                filter,
                DocumentMapper.toDocument(replacement),
                new ReplaceOptions().upsert(upsert)
        );
    }

    public DeleteResult deleteOne(String collectionName, Bson filter) {
        return collection(collectionName).deleteOne(filter);
    }

    public DeleteResult deleteMany(String collectionName, Bson filter) {
        return collection(collectionName).deleteMany(filter);
    }

    public BulkWriteResult bulkWrite(String collectionName, List<? extends WriteModel<Document>> requests, boolean ordered) {
        return collection(collectionName).bulkWrite(requests, new BulkWriteOptions().ordered(ordered));
    }

    /**
     * 지정한 키 필드(예: {@code "_id"} 또는 비즈니스 유니크 키)를 기준으로 고속 대량 Upsert를 수행합니다.
     */
    public BulkWriteResult bulkUpsert(String collectionName, List<?> items, String keyField) {
        if (keyField == null || keyField.isBlank()) {
            throw new IllegalArgumentException("keyField는 비어 있을 수 없습니다.");
        }
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("bulkUpsert 대상 리스트는 비어 있을 수 없습니다.");
        }

        var models = new ArrayList<WriteModel<Document>>(items.size());
        var replaceOptions = new ReplaceOptions().upsert(true);

        for (Object item : items) {
            Document doc = DocumentMapper.toDocument(item);
            Object keyValue = doc.get(keyField);
            if (keyValue == null && "_id".equals(keyField)) {
                keyValue = doc.get("id");
            }
            if (keyValue == null) {
                throw new IllegalArgumentException("bulkUpsert 문서에 키 필드 '%s' 값이 존재하지 않습니다.".formatted(keyField));
            }
            models.add(new ReplaceOneModel<>(Filters.eq(keyField, keyValue), doc, replaceOptions));
        }

        return bulkWrite(collectionName, models, false);
    }

    public CompletableFuture<InsertManyResult> insertManyAsync(String collectionName, List<?> items) {
        return CompletableFuture.supplyAsync(() -> insertMany(collectionName, items), DatabaseService.virtualExecutor());
    }

    public CompletableFuture<BulkWriteResult> bulkUpsertAsync(String collectionName, List<?> items, String keyField) {
        return CompletableFuture.supplyAsync(() -> bulkUpsert(collectionName, items, keyField), DatabaseService.virtualExecutor());
    }

    // endregion

    // region === 트랜잭션 (ReplicaSet / Sharded Cluster) ===

    public <T> T inTransaction(SqlFunction<ClientSession, T> work) {
        Objects.requireNonNull(work, "work는 null일 수 없습니다.");
        try (ClientSession session = mongoClient.startSession()) {
            return session.withTransaction(() -> {
                try {
                    return work.apply(session);
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new DatabaseException("MongoDB 트랜잭션 실행 중 오류가 발생했습니다.", e);
                }
            });
        }
    }

    // endregion

    @Override
    public void close() {
        if (ownsClient) {
            mongoClient.close();
        }
    }
}
