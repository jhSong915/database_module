package com.dbmodule.orm.mybatis;

import com.dbmodule.DatabaseConfig;
import com.dbmodule.DatabaseService;
import com.dbmodule.DatabaseType;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MyBatisIntegrationTest {

    public static class AccountDto {
        private long id;
        private String ownerName;
        private int balance;

        public long getId() { return id; }
        public void setId(long id) { this.id = id; }
        public String getOwnerName() { return ownerName; }
        public void setOwnerName(String ownerName) { this.ownerName = ownerName; }
        public int getBalance() { return balance; }
        public void setBalance(int balance) { this.balance = balance; }
    }

    public interface AccountMapper {
        @Insert("INSERT INTO accounts (id, owner_name, balance) VALUES (#{id}, #{ownerName}, #{balance})")
        int insert(@Param("id") long id, @Param("ownerName") String ownerName, @Param("balance") int balance);

        @Select("SELECT id, owner_name, balance FROM accounts ORDER BY id")
        List<AccountDto> findAll();
    }

    public interface AccountXmlMapper {
        String selectDialectTag();
        AccountDto findById(long id);
    }

    @Test
    void mybatisAnnotationXmlTransactionBatchAndSharedPoolOnH2() throws Exception {
        try (DatabaseService db = DatabaseService.of("jdbc:h2:mem:mybatis_h2_test;DB_CLOSE_DELAY=-1", "sa", "")) {
            db.execute("CREATE TABLE accounts (id BIGINT PRIMARY KEY, owner_name VARCHAR(100), balance INT)");

            MyBatisTemplate mybatis = MyBatisSupport.builder(db)
                    .addMapper(AccountMapper.class)
                    .addXmlMapper("mappers/AccountXmlMapper.xml")
                    .build();

            // 1. databaseId="h2" XML 분기 쿼리 자동 선택 검증
            String tag = mybatis.withMapper(AccountXmlMapper.class, AccountXmlMapper::selectDialectTag);
            assertEquals("FROM_H2_XML", tag);

            // 2. 트랜잭션 커밋 + camelCase 자동 매핑 검증
            mybatis.inTransactionVoid(AccountMapper.class, m -> {
                m.insert(1L, "Alice", 1000);
                m.insert(2L, "Bob", 2000);
            });

            List<AccountDto> all = mybatis.withMapper(AccountMapper.class, AccountMapper::findAll);
            assertEquals(2, all.size());
            assertEquals("Alice", all.get(0).getOwnerName());

            // 3. 트랜잭션 예외 시 자동 롤백 검증
            assertThrows(IllegalStateException.class, () ->
                    mybatis.inTransactionVoid(AccountMapper.class, m -> {
                        m.insert(3L, "RollbackUser", 9999);
                        throw new IllegalStateException("강제 롤백");
                    }));
            assertEquals(2, db.scalar("SELECT COUNT(*) FROM accounts", Integer.class));

            // 4. MyBatis BATCH 실행기 + DatabaseService.bulkMerge 혼합 사용 (동일 HikariCP 공유)
            mybatis.inBatchTransactionVoid(session -> {
                AccountMapper m = session.getMapper(AccountMapper.class);
                m.insert(3L, "Charlie", 3000);
                m.insert(4L, "Diana", 4000);
            });

            db.bulkMerge(
                    "accounts",
                    List.of(Map.of("id", 1L, "owner_name", "Alice-VIP", "balance", 5000)),
                    new String[]{"id"},
                    new String[]{"owner_name", "balance"},
                    new String[]{"id", "owner_name", "balance"}
            );

            AccountDto updated = mybatis.withMapperAsync(AccountXmlMapper.class, m -> m.findById(1L)).join();
            assertNotNull(updated);
            assertEquals("Alice-VIP", updated.getOwnerName());
            assertEquals(5000, updated.getBalance());
            assertEquals(4, db.scalar("SELECT COUNT(*) FROM accounts", Integer.class));
        }
    }

    @Test
    void mybatisAutoSelectsSqliteDatabaseIdInXmlMapper() {
        try (DatabaseService sqlite = DatabaseService.of(
                DatabaseConfig.builder(DatabaseType.SQLITE).database(":memory:").build())) {

            MyBatisTemplate mybatis = MyBatisSupport.builder(sqlite)
                    .addXmlMapper("mappers/AccountXmlMapper.xml")
                    .build();

            String tag = mybatis.withMapper(AccountXmlMapper.class, AccountXmlMapper::selectDialectTag);
            assertEquals("FROM_SQLITE_XML", tag);
        }
    }
}
