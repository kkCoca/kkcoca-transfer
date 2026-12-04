package io.kkcoca.transfer.database.bootstrap.supplement.normalize;

import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 默认结构归一化器测试，验证数据库物理表名解析和大小写歧义保护。
 *
 * @author by AI.Coding
 * @date 2026-07-12
 */
public class DefaultSchemaNormalizerTest {

    /**
     * 归一化结果应同时保留业务逻辑名和当前数据源元数据返回的物理名。
     *
     * @throws Exception SQLite 元数据读取异常
     */
    @Test
    public void normalizeShouldRetainLogicalAndPhysicalTableNames() throws Exception {
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(connection, true);
        try (Statement statement = connection.createStatement()) {
            statement.execute("create table order_header(ID integer primary key)");

            io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable table =
                    new DefaultSchemaNormalizer().normalize(dataSource,
                            Collections.singletonList("ORDER_HEADER"), DatabaseType.SQLITE)
                            .getTable("ORDER_HEADER");

            Assert.assertNotNull(table);
            Assert.assertEquals("ORDER_HEADER", table.getLogicalName());
            Assert.assertEquals("order_header", table.getPhysicalName());
        } finally {
            dataSource.destroy();
        }
    }

    /**
     * 大小写敏感库存在多个仅大小写不同的候选表且无精确匹配时必须阻断。
     *
     * @throws Exception 模拟 JDBC 元数据异常
     */
    @Test
    public void normalizeShouldRejectAmbiguousCaseInsensitiveMatches() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        ResultSet tables = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(connection.getCatalog()).thenReturn("test");
        when(metaData.getTables(anyString(), isNull(), anyString(), any(String[].class))).thenReturn(tables);
        when(tables.next()).thenReturn(true, true, false);
        when(tables.getString("TABLE_NAME")).thenReturn("ORDER_HEADER", "order_header");
        when(tables.getString("TABLE_CAT")).thenReturn("test");
        when(tables.getString("TABLE_SCHEM")).thenReturn(null);

        try {
            new DefaultSchemaNormalizer().normalize(dataSource,
                    Collections.singletonList("Order_Header"), DatabaseType.MYSQL);
            Assert.fail("大小写匹配不唯一时应阻断结构补齐");
        } catch (IllegalStateException e) {
            Assert.assertTrue(e.getMessage().contains("读取数据库元数据失败"));
            Assert.assertTrue(e.getCause().getMessage().contains("表名匹配不唯一"));
        }
    }

    /**
     * 当前 catalog 缺表时不得借用其他 catalog 中的同名表，必须按“缺表”返回未命中，
     * 交由结构补齐阶段生成建表差异，而不是抛错阻断激活。
     *
     * @throws Exception 模拟 JDBC 元数据异常
     */
    @Test
    public void normalizeShouldTreatMissingTableInCurrentCatalogAsAbsent() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        ResultSet currentCatalogTables = mock(ResultSet.class);
        ResultSet foreignCatalogTables = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(connection.getCatalog()).thenReturn("main_test");
        when(metaData.getTables(eq("main_test"), isNull(), anyString(), any(String[].class)))
                .thenReturn(currentCatalogTables);
        when(currentCatalogTables.next()).thenReturn(false);
        when(metaData.getTables(isNull(), isNull(), eq("%"), any(String[].class)))
                .thenReturn(foreignCatalogTables);
        when(foreignCatalogTables.next()).thenReturn(true, false);
        when(foreignCatalogTables.getString("TABLE_NAME")).thenReturn("ORDER_HEADER");
        when(foreignCatalogTables.getString("TABLE_CAT")).thenReturn("other_test");
        when(foreignCatalogTables.getString("TABLE_SCHEM")).thenReturn(null);

        io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema schema =
                new DefaultSchemaNormalizer().normalize(dataSource,
                        Collections.singletonList("ORDER_HEADER"), DatabaseType.MYSQL);

        Assert.assertNull("当前 catalog 缺表时不能借用其他 catalog 的同名表，应按缺表返回未命中",
                schema.getTable("ORDER_HEADER"));
    }

    /** 金仓结构归一化必须把表扫描限制到当前专用 Schema。 */
    @Test
    public void normalizeShouldRestrictKingbaseMetadataToCurrentSchema() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        ResultSet tables = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(connection.getCatalog()).thenReturn(null);
        when(connection.getSchema()).thenReturn("transfer_kingbase_source");
        when(metaData.getTables(isNull(), eq("transfer_kingbase_source"),
                anyString(), any(String[].class))).thenReturn(tables);
        when(tables.next()).thenReturn(false);

        new DefaultSchemaNormalizer().normalize(dataSource,
                Collections.singletonList("ORDER_HEADER"), DatabaseType.KINGBASE);

        verify(metaData, atLeastOnce()).getTables(isNull(), eq("transfer_kingbase_source"),
                eq("ORDER_HEADER"), any(String[].class));
    }

    /** Oscar 结构归一化必须把表扫描限制到当前专用用户 Schema。 */
    @Test
    public void normalizeShouldRestrictOscarMetadataToCurrentSchema() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        ResultSet tables = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(connection.getCatalog()).thenReturn(null);
        when(metaData.getUserName()).thenReturn("transfer_oscar_archive");
        when(metaData.getTables(isNull(), eq("TRANSFER_OSCAR_ARCHIVE"),
                anyString(), any(String[].class))).thenReturn(tables);
        when(tables.next()).thenReturn(false);

        new DefaultSchemaNormalizer().normalize(dataSource,
                Collections.singletonList("ORDER_HEADER"), DatabaseType.OSCAR);

        verify(metaData, atLeastOnce()).getTables(isNull(), eq("TRANSFER_OSCAR_ARCHIVE"),
                eq("ORDER_HEADER"), any(String[].class));
    }

    /** Oracle 索引元数据读取必须允许近似统计，避免 JDBC 驱动隐式收集整表统计信息。 */
    @Test
    public void normalizeShouldUseApproximateIndexStatisticsForOracle() throws Exception {
        verifyIndexInfoApproximate(DatabaseType.ORACLE, true);
    }

    /** 非 Oracle 数据库必须保留原有精确索引元数据行为。 */
    @Test
    public void normalizeShouldKeepExactIndexStatisticsForOtherDatabases() throws Exception {
        verifyIndexInfoApproximate(DatabaseType.SQLITE, false);
    }

    /** 构造最小元数据读取链并验证 getIndexInfo 的 approximate 参数。 */
    private void verifyIndexInfoApproximate(DatabaseType databaseType, boolean expectedApproximate) throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        ResultSet tables = mock(ResultSet.class);
        ResultSet primaryKeys = mock(ResultSet.class);
        ResultSet columns = mock(ResultSet.class);
        ResultSet importedKeys = mock(ResultSet.class);
        ResultSet indexes = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(connection.getCatalog()).thenReturn(null);
        when(metaData.getTables(isNull(), isNull(), eq("ORDER_HEADER"), any(String[].class)))
                .thenReturn(tables);
        when(tables.next()).thenReturn(true, false);
        when(tables.getString("TABLE_NAME")).thenReturn("ORDER_HEADER");
        when(tables.getString("TABLE_CAT")).thenReturn(null);
        when(tables.getString("TABLE_SCHEM")).thenReturn(null);
        when(metaData.getPrimaryKeys(isNull(), isNull(), eq("ORDER_HEADER"))).thenReturn(primaryKeys);
        when(metaData.getColumns(isNull(), isNull(), eq("ORDER_HEADER"), isNull())).thenReturn(columns);
        when(metaData.getImportedKeys(isNull(), isNull(), eq("ORDER_HEADER"))).thenReturn(importedKeys);
        when(metaData.getIndexInfo(isNull(), isNull(), eq("ORDER_HEADER"), eq(false),
                eq(expectedApproximate))).thenReturn(indexes);
        when(primaryKeys.next()).thenReturn(false);
        when(columns.next()).thenReturn(false);
        when(importedKeys.next()).thenReturn(false);
        when(indexes.next()).thenReturn(false);
        if (DatabaseType.ORACLE == databaseType) {
            PreparedStatement statement = mock(PreparedStatement.class);
            ResultSet unsupportedIndexes = mock(ResultSet.class);
            when(connection.prepareStatement(anyString())).thenReturn(statement);
            when(statement.executeQuery()).thenReturn(unsupportedIndexes);
            when(unsupportedIndexes.next()).thenReturn(false);
        }

        new DefaultSchemaNormalizer().normalize(dataSource,
                Collections.singletonList("ORDER_HEADER"), databaseType);

        verify(metaData).getIndexInfo(isNull(), isNull(), eq("ORDER_HEADER"), eq(false),
                eq(expectedApproximate));
    }
}
