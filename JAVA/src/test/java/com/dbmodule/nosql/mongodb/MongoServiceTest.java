package com.dbmodule.nosql.mongodb;

import com.dbmodule.DatabaseConfig;
import com.dbmodule.DatabaseRegistry;
import com.mongodb.MongoClientSettings;
import com.mongodb.bulk.BulkWriteResult;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.BulkWriteOptions;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.WriteModel;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MongoServiceTest {

    enum EventLevel { INFO, WARN, ERROR }

    record AuditEvent(String id, String serviceName, EventLevel level, int count, LocalDateTime createdAt) {}

    @Test
    void buildsMongoConfigFromUriAndHostBuilder() {
        MongoConfig fromUri = MongoConfig.of("mongodb://user:pass@mongo.internal:27018/analytics?authSource=admin");
        assertEquals("analytics", fromUri.database());
        MongoClientSettings settings = fromUri.toMongoClientSettings();
        assertEquals(20, settings.getConnectionPoolSettings().getMaxSize());

        MongoConfig fromHost = MongoConfig.builder()
                .host("db.local")
                .port(27017)
                .database("logs")
                .username("admin")
                .password("s@cret")
                .authSource("admin")
                .maxPoolSize(50)
                .minPoolSize(5)
                .build();
        assertEquals("logs", fromHost.database());
        assertTrue(fromHost.uri().contains("s%40cret@db.local:27017/logs?authSource=admin"));
        assertEquals(50, fromHost.toMongoClientSettings().getConnectionPoolSettings().getMaxSize());
        assertEquals(5, fromHost.toMongoClientSettings().getConnectionPoolSettings().getMinSize());
    }

    @Test
    void mapsRecordAndDocumentBidirectionally() {
        ObjectId oid = new ObjectId();
        LocalDateTime time = LocalDateTime.of(2026, 12, 5, 22, 30, 0);

        Document rawDoc = new Document()
                .append("_id", oid)
                .append("service_name", "billing-api")
                .append("level", "ERROR")
                .append("count", 7)
                .append("createdAt", Date.from(time.toInstant(ZoneOffset.UTC)));

        AuditEvent mapped = DocumentMapper.fromDocument(rawDoc, AuditEvent.class);
        assertEquals(oid.toHexString(), mapped.id());
        assertEquals("billing-api", mapped.serviceName());
        assertEquals(EventLevel.ERROR, mapped.level());
        assertEquals(7, mapped.count());
        assertEquals(time, mapped.createdAt());

        Document serialized = DocumentMapper.toDocument(mapped);
        assertEquals("billing-api", serialized.getString("serviceName"));
        assertEquals("ERROR", serialized.getString("level"));
        assertEquals(7, serialized.getInteger("count"));
        assertEquals(Instant.from(time.toInstant(ZoneOffset.UTC)), serialized.getDate("createdAt").toInstant());
    }

    @Test
    @SuppressWarnings("unchecked")
    void supportsCrudBulkUpsertPingAsyncAndSpringDataMongoTemplate() {
        MongoClient mockClient = mock(MongoClient.class);
        MongoDatabase mockDb = mock(MongoDatabase.class);
        MongoCollection<Document> mockCollection = mock(MongoCollection.class);
        FindIterable<Document> mockFindIterable = mock(FindIterable.class);

        when(mockClient.getDatabase("appdb")).thenReturn(mockDb);
        when(mockDb.getName()).thenReturn("appdb");
        when(mockDb.getCollection("events")).thenReturn(mockCollection);
        when(mockDb.runCommand(any(Bson.class))).thenReturn(new Document("ok", 1.0));
        when(mockCollection.find()).thenReturn(mockFindIterable);
        when(mockFindIterable.into(anyCollection())).thenAnswer(inv -> {
            List<Document> target = inv.getArgument(0);
            target.add(new Document("_id", "e-1")
                    .append("serviceName", "auth")
                    .append("level", "INFO")
                    .append("count", 3)
                    .append("createdAt", Date.from(Instant.parse("2026-12-05T10:00:00Z"))));
            return target;
        });

        BulkWriteResult mockBulkResult = mock(BulkWriteResult.class);
        when(mockCollection.bulkWrite(anyList(), any(BulkWriteOptions.class))).thenReturn(mockBulkResult);

        MongoService mongo = MongoService.of(mockClient, "appdb");

        // 1. Ping 헬스체크 (동기 & 비동기)
        assertTrue(mongo.testConnection());
        assertTrue(mongo.testConnectionAsync().join());

        // 2. Record 자동 매핑 조회 (가상 스레드 비동기)
        List<AuditEvent> events = mongo.findForListAsync("events", null, AuditEvent.class).join();
        assertEquals(1, events.size());
        assertEquals("e-1", events.getFirst().id());
        assertEquals(EventLevel.INFO, events.getFirst().level());

        // 3. 고속 bulkUpsert (ReplaceOneModel + upsert=true)
        mongo.bulkUpsert(
                "events",
                List.of(
                        Map.of("_id", "e-1", "serviceName", "auth", "count", 4),
                        Map.of("_id", "e-2", "serviceName", "order", "count", 1)
                ),
                "_id"
        );

        ArgumentCaptor<List<WriteModel<Document>>> modelsCaptor = ArgumentCaptor.forClass(List.class);
        verify(mockCollection).bulkWrite(modelsCaptor.capture(), any(BulkWriteOptions.class));
        List<WriteModel<Document>> capturedModels = modelsCaptor.getValue();
        assertEquals(2, capturedModels.size());
        assertInstanceOf(ReplaceOneModel.class, capturedModels.getFirst());
        assertTrue(((ReplaceOneModel<Document>) capturedModels.getFirst()).getReplaceOptions().isUpsert());

        // 4. Spring Data MongoDB 브리지 생성 및 동일 MongoClient 공유 확인
        MongoTemplate template = SpringDataMongoSupport.createTemplate(mongo);
        assertNotNull(template);
        assertEquals("appdb", template.getDb().getName());

        // 외부 주입 클라이언트는 close() 시 닫지 않음
        mongo.close();
        verify(mockClient, never()).close();
    }

    @Test
    void integratesRdbmsAndMongoInUnifiedDatabaseRegistry() {
        MongoClient mockClient = mock(MongoClient.class);
        MongoDatabase mockDb = mock(MongoDatabase.class);
        when(mockClient.getDatabase("logs")).thenReturn(mockDb);
        when(mockDb.runCommand(any(Bson.class))).thenReturn(new Document("ok", 1.0));

        try (DatabaseRegistry registry = new DatabaseRegistry()) {
            registry.register("main-h2", DatabaseConfig.of("jdbc:h2:mem:unified_reg_h2;DB_CLOSE_DELAY=-1", "sa", ""))
                    .registerMongo("log-mongo", MongoService.of(mockClient, "logs"));

            assertTrue(registry.contains("main-h2"));
            assertTrue(registry.containsMongo("log-mongo"));
            assertEquals(Map.of("main-h2", true, "log-mongo", true), registry.healthCheckAll());
            assertEquals(Map.of("log-mongo", true), registry.healthCheckMongoAll());
        }
    }
}
