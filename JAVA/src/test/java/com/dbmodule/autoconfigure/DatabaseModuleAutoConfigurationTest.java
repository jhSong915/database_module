package com.dbmodule.autoconfigure;

import com.dbmodule.DatabaseRegistry;
import com.dbmodule.DatabaseService;
import com.dbmodule.DatabaseType;
import com.dbmodule.nosql.mongodb.MongoService;
import com.dbmodule.nosql.mongodb.SpringDataMongoSupport;
import com.mongodb.client.MongoClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseModuleAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    DatabaseModuleDataSourceAutoConfiguration.class,
                    DatabaseModuleMongoAutoConfiguration.class,
                    DataSourceAutoConfiguration.class,
                    JdbcTemplateAutoConfiguration.class,
                    DatabaseModuleAutoConfiguration.class
            ));

    @Test
    void registersMultiDatabasesRegistryPrimaryServiceAndSharedDataSource() {
        contextRunner
                .withPropertyValues(
                        "dbmodule.primary=main-h2",
                        "dbmodule.databases.main-h2.url=jdbc:h2:mem:boot4_multi_h2;DB_CLOSE_DELAY=-1",
                        "dbmodule.databases.main-h2.username=sa",
                        "dbmodule.databases.main-h2.password=",
                        "dbmodule.databases.sub-sqlite.type=SQLITE",
                        "dbmodule.databases.sub-sqlite.database=:memory:"
                )
                .run(context -> {
                    assertNotNull(context.getBean(DatabaseRegistry.class));
                    assertNotNull(context.getBean(DatabaseService.class));
                    assertNotNull(context.getBean(DataSource.class));
                    assertNotNull(context.getBean(JdbcTemplate.class));

                    DatabaseRegistry registry = context.getBean(DatabaseRegistry.class);
                    DatabaseService primary = context.getBean(DatabaseService.class);
                    JdbcTemplate jdbcTemplate = context.getBean(JdbcTemplate.class);

                    assertEquals(DatabaseType.H2, primary.getDatabaseType());
                    assertEquals(DatabaseType.SQLITE, registry.get("sub-sqlite").getDatabaseType());
                    assertEquals(Map.of("main-h2", true, "sub-sqlite", true), registry.healthCheckAll());

                    // primary DatabaseService와 Spring JdbcTemplate이 동일한 HikariCP DataSource 공유 검증
                    primary.execute("CREATE TABLE boot_test (id INT PRIMARY KEY, label VARCHAR(50))");
                    jdbcTemplate.update("INSERT INTO boot_test (id, label) VALUES (?, ?)", 1, "SPRING_BOOT_4");
                    String label = primary.scalar("SELECT label FROM boot_test WHERE id = :id", String.class, Map.of("id", 1));
                    assertEquals("SPRING_BOOT_4", label);
                });
    }

    @Test
    void wrapsStandardSpringBootDataSourceWhenDbmoduleDatabasesNotConfigured() {
        contextRunner
                .withPropertyValues(
                        "spring.datasource.url=jdbc:h2:mem:boot4_std_ds;DB_CLOSE_DELAY=-1",
                        "spring.datasource.username=sa",
                        "spring.datasource.password="
                )
                .run(context -> {
                    DatabaseService db = context.getBean(DatabaseService.class);
                    DatabaseRegistry registry = context.getBean(DatabaseRegistry.class);

                    assertEquals(DatabaseType.H2, db.getDatabaseType());
                    assertSame(db, registry.get("default"));
                    assertEquals(1, db.scalar("SELECT 1", Integer.class));
                });
    }

    @Test
    void backsOffWhenDisabledViaProperty() {
        contextRunner
                .withPropertyValues(
                        "dbmodule.enabled=false",
                        "spring.datasource.url=jdbc:h2:mem:boot4_disabled;DB_CLOSE_DELAY=-1",
                        "spring.datasource.username=sa"
                )
                .run(context -> {
                    assertFalse(context.containsBean("databaseService"));
                    assertFalse(context.containsBean("databaseRegistry"));
                });
    }

    @Test
    void registersRdbmsAndMultipleMongoInstancesInSingleRegistry() {
        contextRunner
                .withPropertyValues(
                        "dbmodule.primary=main-h2",
                        "dbmodule.databases.main-h2.url=jdbc:h2:mem:boot4_rdbms_mongo;DB_CLOSE_DELAY=-1",
                        "dbmodule.databases.main-h2.username=sa",
                        "dbmodule.primary-mongo=main-mongo",
                        "dbmodule.mongodb.main-mongo.uri=mongodb://localhost:27017/appdb",
                        "dbmodule.mongodb.log-mongo.host=localhost",
                        "dbmodule.mongodb.log-mongo.port=27017",
                        "dbmodule.mongodb.log-mongo.database=logdb"
                )
                .run(context -> {
                    DatabaseRegistry registry = context.getBean(DatabaseRegistry.class);
                    DatabaseService rdbms = context.getBean(DatabaseService.class);
                    MongoService primaryMongo = context.getBean(MongoService.class);
                    MongoClient primaryMongoClient = context.getBean(MongoClient.class);

                    assertEquals(DatabaseType.H2, rdbms.getDatabaseType());
                    assertEquals("appdb", primaryMongo.databaseName());
                    assertSame(primaryMongo.mongoClient(), primaryMongoClient);
                    assertEquals("logdb", registry.getMongo("log-mongo").databaseName());
                    assertNotNull(SpringDataMongoSupport.createTemplate(primaryMongo));
                });
    }

    @Test
    void registersMongoOnlyWithoutRdbmsConfiguration() {
        contextRunner
                .withPropertyValues(
                        "dbmodule.mongodb.only-mongo.host=localhost",
                        "dbmodule.mongodb.only-mongo.database=onlydb"
                )
                .run(context -> {
                    DatabaseRegistry registry = context.getBean(DatabaseRegistry.class);
                    MongoService mongo = context.getBean(MongoService.class);
                    assertEquals("onlydb", mongo.databaseName());
                    assertSame(mongo, registry.getMongo("only-mongo"));
                });
    }
}
