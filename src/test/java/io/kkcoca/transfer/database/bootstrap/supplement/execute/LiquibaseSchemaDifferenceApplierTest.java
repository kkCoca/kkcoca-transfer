package io.kkcoca.transfer.database.bootstrap.supplement.execute;

import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaSupplementResult;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;

import static org.mockito.Mockito.mock;

/**
 * 结构补齐差异应用器单元测试，验证危险 DDL 不会执行。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class LiquibaseSchemaDifferenceApplierTest {

    /**
     * 差异应用器遇到 drop 语句时应拒绝执行。
     */
    @Test
    public void executeShouldRejectDangerousDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class), Arrays.asList("drop table ORDER_HEADER"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
    }

    /**
     * 差异应用器遇到 rename 语句时应拒绝执行，避免 Liquibase 对部分数据库生成重建表方案。
     */
    @Test
    public void executeShouldRejectRenameDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class),
                Arrays.asList("alter table ORDER_HEADER rename to ORDER_HEADER_temporary"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
    }

    /**
     * 差异应用器遇到 add constraint 语句时应拒绝执行，避免约束类变更绕过补齐计划器。
     */
    @Test
    public void executeShouldRejectAddConstraintDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class),
                Arrays.asList("alter table ORDER_HEADER add constraint UK_ORDER_CODE unique (SUBJECT)"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
    }

    /**
     * 差异应用器遇到夹带 unique 约束的 add column 语句时应拒绝执行。
     */
    @Test
    public void executeShouldRejectAddColumnWithUniqueConstraintDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class),
                Arrays.asList("alter table ORDER_HEADER add EXT_FIELD varchar(100) unique"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
    }

    /**
     * 差异应用器遇到 add primary key 语句时应拒绝执行。
     */
    @Test
    public void executeShouldRejectAddPrimaryKeyDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class),
                Arrays.asList("alter table ORDER_HEADER add primary key (ID)"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
    }

    /**
     * 差异应用器遇到建表语句内夹带 foreign key 时应拒绝执行。
     */
    @Test
    public void executeShouldRejectCreateTableWithForeignKeyDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class), Arrays.asList(
                "create table ORDER_ITEM (ID integer primary key, SUMMARY_ID integer, foreign key (SUMMARY_ID) references ORDER_HEADER(ID))"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
        Assert.assertEquals("结构补齐 DDL 未通过安全校验", result.getErrorMessage());
    }

    /**
     * 差异应用器遇到建表语句内夹带 unique 约束时应拒绝执行。
     */
    @Test
    public void executeShouldRejectCreateTableWithUniqueConstraintDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class),
                Arrays.asList("create table ORDER_HEADER (ID integer primary key, SUBJECT varchar(100) unique)"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
        Assert.assertEquals("结构补齐 DDL 未通过安全校验", result.getErrorMessage());
    }

    /**
     * 差异应用器遇到建表语句内夹带 check 约束时应拒绝执行。
     */
    @Test
    public void executeShouldRejectCreateTableWithCheckConstraintDdl() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();

        SchemaSupplementResult result = executor.executeDdl(mock(DataSource.class),
                Arrays.asList("create table ORDER_HEADER (ID integer primary key, SORT integer check (SORT > 0))"));

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, result.getExecutedCount());
        Assert.assertEquals("结构补齐 DDL 未通过安全校验", result.getErrorMessage());
    }

    /**
     * 差异应用器遇到普通新增字段语句时应允许执行。
     *
     * @throws Exception SQLite 内存库连接失败时抛出
     */
    @Test
    public void executeShouldAllowAddColumnDdl() throws Exception {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(connection, true);
        try {
            JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
            // 先创建目标表，再用差异应用器验证新增字段白名单的真实执行路径。
            jdbcTemplate.execute("create table ORDER_HEADER (ID integer primary key)");

            SchemaSupplementResult result = executor.executeDdl(dataSource,
                    Arrays.asList("alter table ORDER_HEADER add EXT_FIELD varchar(100)"));

            Assert.assertTrue(result.getErrorMessage(), result.isSuccess());
            Assert.assertEquals(1, result.getExecutedCount());
            Integer count = jdbcTemplate.queryForObject(
                    "select count(1) from pragma_table_info('ORDER_HEADER') where name = 'EXT_FIELD'", Integer.class);
            Assert.assertEquals(Integer.valueOf(1), count);
        } finally {
            connection.close();
        }
    }

    /**
     * 差异应用器遇到只包含主键的建表语句时应允许执行。
     *
     * @throws Exception SQLite 内存库连接失败时抛出
     */
    @Test
    public void executeShouldAllowCreateTableWithPrimaryKeyDdl() throws Exception {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(connection, true);
        try {
            SchemaSupplementResult result = executor.executeDdl(dataSource,
                    Arrays.asList("create table ORDER_HEADER (ID integer primary key, SUBJECT varchar(100))"));

            Assert.assertTrue(result.getErrorMessage(), result.isSuccess());
            Assert.assertEquals(1, result.getExecutedCount());
        } finally {
            connection.close();
        }
    }

    /** PostgreSQL/Kingbase 生成的具名主键约束应属于缺表补齐白名单。 */
    @Test
    public void executeShouldAllowCreateTableWithNamedPrimaryKeyDdl() throws Exception {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(connection, true);
        try {
            SchemaSupplementResult result = executor.executeDdl(dataSource, Arrays.asList(
                    "create table ORDER_HEADER (ID integer not null, "
                            + "constraint \"ORDER_HEADER_pkey\" primary key (ID))"));

            Assert.assertTrue(result.getErrorMessage(), result.isSuccess());
            Assert.assertEquals(1, result.getExecutedCount());
        } finally {
            connection.close();
        }
    }

    /** GBase 已存在等价列组索引时，-350 应按幂等成功处理。 */
    @Test
    public void gbaseDuplicateColumnIndexShouldBeIgnorable() {
        LiquibaseSchemaDifferenceApplier executor = new LiquibaseSchemaDifferenceApplier();
        SQLException databaseFailure = new SQLException("列（或一组列）中已经存在索引。", "S0011", -350);
        RuntimeException wrapped = new RuntimeException(databaseFailure);

        Assert.assertTrue(executor.isIgnorableDdlExecutionFailure(DatabaseType.GBASE,
                "CREATE UNIQUE INDEX IDX_ORDER_ID ON ORDER_HEADER(ID)", wrapped));
        Assert.assertFalse(executor.isIgnorableDdlExecutionFailure(DatabaseType.MYSQL,
                "CREATE UNIQUE INDEX IDX_ORDER_ID ON ORDER_HEADER(ID)", wrapped));
        Assert.assertFalse(executor.isIgnorableDdlExecutionFailure(DatabaseType.GBASE,
                "ALTER TABLE ORDER_HEADER ADD EXT_FIELD VARCHAR(10)", wrapped));
    }}
