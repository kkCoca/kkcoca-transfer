package io.kkcoca.transfer.database.bootstrap.supplement.execute;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalColumn;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiff;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import liquibase.database.core.MySQLDatabase;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Liquibase 结构差异应用器 DDL 测试，验证缺表时建表和索引 DDL 的生成顺序。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class LiquibaseSchemaDifferenceApplierDdlTest {

    /** 测试连接。 */
    private Connection connection;

    /** 测试数据源。 */
    private SingleConnectionDataSource dataSource;

    /**
     * 初始化测试数据源。
     *
     * @throws Exception 创建连接失败时抛出
     */
    @Before
    public void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        dataSource = new SingleConnectionDataSource(connection, true);
    }

    /**
     * 释放测试数据源。
     */
    @After
    public void tearDown() {
        dataSource.destroy();
    }

    /**
     * 索引生命周期应通过 Liquibase 生成建索引和删索引 DDL。
     */
    @Test
    public void generateIndexLifecycleDdlShouldUseLiquibaseStatements() {
        LogicalIndex index = new LogicalIndex("IDX_AFFAIR_MEMBER", false, Arrays.asList("MEMBER_ID"), false);
        LiquibaseSchemaDifferenceApplier applier = new LiquibaseSchemaDifferenceApplier();

        List<String> createDdls = applier.generateCreateIndexDdl(
                dataSource, DatabaseType.SQLITE, "ORDER_TASK", index);
        List<String> dropDdls = applier.generateDropIndexDdl(
                dataSource, DatabaseType.SQLITE, "ORDER_TASK", "IDX_AFFAIR_MEMBER");

        Assert.assertEquals(1, createDdls.size());
        Assert.assertTrue(createDdls.get(0).toLowerCase().startsWith("create index"));
        Assert.assertTrue(createDdls.get(0).contains("IDX_AFFAIR_MEMBER"));
        Assert.assertEquals(1, dropDdls.size());
        Assert.assertTrue(dropDdls.get(0).toLowerCase().startsWith("drop index"));
        Assert.assertTrue(dropDdls.get(0).contains("IDX_AFFAIR_MEMBER"));
    }
    /**
     * 缺表补齐应按建表、普通索引、唯一索引顺序生成 DDL，且不重复生成索引。
     */
    @Test
    public void generateDdlShouldCreateTableThenIndexesWhenTableMissing() {
        LogicalTable table = new LogicalTable("ORDER_HEADER");
        table.addColumn(new LogicalColumn("ID", Types.BIGINT, "BIGINT", 19, 19, 0,
                false, null, true, 1));
        table.addColumn(new LogicalColumn("SUBJECT", Types.VARCHAR, "VARCHAR", 100, 100, 0,
                true, null, false, 2));
        table.addPrimaryKeyColumn("ID");
        LogicalIndex normalIndex = new LogicalIndex("IDX_ORDER_HEADER_CODE", false,
                Arrays.asList("SUBJECT"), false);
        LogicalIndex uniqueIndex = new LogicalIndex("UK_ORDER_HEADER_CODE", true,
                Arrays.asList("SUBJECT"), false);
        table.addIndex(normalIndex);
        table.addIndex(uniqueIndex);
        List<SchemaDiff> diffs = new ArrayList<SchemaDiff>();
        diffs.add(SchemaDiff.missingTable(table));
        diffs.add(SchemaDiff.missingIndex("ORDER_HEADER", normalIndex));
        diffs.add(SchemaDiff.missingIndex("ORDER_HEADER", uniqueIndex));

        List<String> ddls = new LiquibaseSchemaDifferenceApplier().generateDdl(diffs, dataSource, DatabaseType.SQLITE);

        Assert.assertEquals(3, ddls.size());
        Assert.assertTrue(ddls.get(0).toLowerCase().startsWith("create table"));
        Assert.assertTrue(ddls.get(1).toLowerCase().startsWith("create index"));
        Assert.assertTrue(ddls.get(2).toLowerCase().startsWith("create unique index"));
    }

    /**
     * MySQL DDL 生成必须保留已经解析出的目标库物理名称大小写。
     */
    @Test
    public void configureDatabaseShouldPreserveMysqlPhysicalIdentifierCase() {
        MySQLDatabase database = new MySQLDatabase();
        LiquibaseSchemaDifferenceApplier applier = new LiquibaseSchemaDifferenceApplier();

        applier.preservePhysicalIdentifierCase(database);

        Assert.assertTrue(database.isCaseSensitive());
    }
}
