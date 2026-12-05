package com.dbmodule.nosql.mongodb;

import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;

import java.util.Objects;

/**
 * {@link MongoService}의 {@code MongoClient} 커넥션 풀을 공유하여
 * Spring Data MongoDB의 {@link MongoDatabaseFactory} 및 {@link MongoTemplate}을 생성하는 브리지.
 */
public final class SpringDataMongoSupport {

    private SpringDataMongoSupport() {
    }

    public static MongoDatabaseFactory createDatabaseFactory(MongoService mongoService) {
        Objects.requireNonNull(mongoService, "mongoService는 null일 수 없습니다.");
        return new SimpleMongoClientDatabaseFactory(mongoService.mongoClient(), mongoService.databaseName());
    }

    public static MongoTemplate createTemplate(MongoService mongoService) {
        return new MongoTemplate(createDatabaseFactory(mongoService));
    }
}
