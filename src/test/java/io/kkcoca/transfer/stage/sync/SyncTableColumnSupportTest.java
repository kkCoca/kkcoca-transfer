package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.stage.sync.DefaultSyncWriter.EntitySqlParameterSource;
import io.kkcoca.transfer.stage.sync.DefaultSyncWriter.SyncSqlProvider;
import io.kkcoca.transfer.test.StubDataSource;
import io.kkcoca.transfer.test.TestTransferRecord;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Types;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 同步表列名支撑能力测试。
 *
 * @author by AI.Coding
 * @date 2026-06-10
 */
public class SyncTableColumnSupportTest {

    /**
     * 虚拟实体应区分缺失列和值为 null 的列。
     */
    @Test
    public void virtualEntityShouldDistinguishMissingColumnAndNullValue() {
        TestTransferRecord summary = new TestTransferRecord();

        summary.set("SUBJECT", null);

        Assert.assertTrue(summary.contains("SUBJECT"));
        Assert.assertFalse(summary.contains("BODY_TYPE"));
        Assert.assertNull(summary.get("SUBJECT"));
    }

    /**
     * 表列支撑能力应按显式数据库列名匹配，包括不符合下划线规范的历史列。
     */
    @Test
    public void tableColumnSupportShouldMatchExplicitDatabaseColumn() {
        TestColumnSupport support = new TestColumnSupport();
        List<String> columns = Arrays.asList("ID", "CASE_ID", "LEGACYOWNERID");

        Assert.assertEquals("CASE_ID", support.requireColumn(columns, "case_id"));
        Assert.assertEquals("LEGACYOWNERID", support.requireColumn(columns, "LEGACYOWNERID"));
    }

    /**
     * SQL 生成器应使用列名集合生成插入 SQL 和参数名。
     */
    @Test
    public void syncSqlProviderShouldUseColumnNames() {
        SyncSqlProvider provider = new SyncSqlProvider();
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);

        String insertSql = provider.buildNamedInsertSql(definition, Arrays.asList("ID", "CASE_ID"));

        Assert.assertEquals("insert into COL_SUMMARY(ID,CASE_ID)values(:ID,:CASE_ID)", insertSql);
    }

    /** KingbaseES 产品名不得因包含 gbase 子串而误识别为 GBase。 */
    @Test
    public void metadataDatabaseTypeShouldRecognizeKingbaseBeforeGbaseSubstring() {
        TestColumnSupport support = new TestColumnSupport();

        Assert.assertEquals(DatabaseType.KINGBASE, support.resolveMetadataDatabaseType(
                "jdbc:kingbase8://127.0.0.1:54321/v5", "KingbaseES"));
        Assert.assertEquals(DatabaseType.GBASE, support.resolveMetadataDatabaseType(
                "jdbc:gbasedbt-sqli://127.0.0.1:5258/test", "GBase Database Server"));
    }

    /** JDBC DatabaseMetaData 的 COLUMN_SIZE 应进入统一列元数据。 */
    @Test
    public void jdbcColumnMetadataShouldIncludeColumnSize() throws Exception {
        DatabaseMetaData metaData = Mockito.mock(DatabaseMetaData.class);
        ResultSet columns = Mockito.mock(ResultSet.class);
        Mockito.when(metaData.getColumns("catalog", "schema", "TEST_TABLE", null))
                .thenReturn(columns);
        Mockito.when(columns.next()).thenReturn(true, false);
        Mockito.when(columns.getString("COLUMN_NAME")).thenReturn("PARAM0");
        Mockito.when(columns.getInt("DATA_TYPE")).thenReturn(Types.VARCHAR);
        Mockito.when(columns.getInt("COLUMN_SIZE")).thenReturn(1024);

        SyncTableColumnSupport.TableColumnMetadata metadata = new TestColumnSupport()
                .readColumnMetadata(metaData, "catalog", "schema", "TEST_TABLE");

        Assert.assertEquals(Integer.valueOf(Types.VARCHAR),
                metadata.getColumnJdbcTypes().get("PARAM0"));
        Assert.assertEquals(Integer.valueOf(1024), metadata.getColumnSizes().get("PARAM0"));
    }

    /** 零行查询元数据应准确区分同名 VARCHAR 和 CLOB 字段。 */
    @Test
    public void queryColumnMetadataShouldUseActualResultSetTypes() throws Exception {
        Connection connection = Mockito.mock(Connection.class);
        Statement clobStatement = Mockito.mock(Statement.class);
        Statement varcharStatement = Mockito.mock(Statement.class);
        ResultSet clobResultSet = Mockito.mock(ResultSet.class);
        ResultSet varcharResultSet = Mockito.mock(ResultSet.class);
        ResultSetMetaData clobMetaData = Mockito.mock(ResultSetMetaData.class);
        ResultSetMetaData varcharMetaData = Mockito.mock(ResultSetMetaData.class);
        Mockito.when(connection.createStatement()).thenReturn(clobStatement, varcharStatement);
        Mockito.when(clobStatement.executeQuery("select * from CTP_CONTENT_ALL where 1=0"))
                .thenReturn(clobResultSet);
        Mockito.when(varcharStatement.executeQuery("select * from CTP_SUPERVISE_LOG where 1=0"))
                .thenReturn(varcharResultSet);
        Mockito.when(clobResultSet.getMetaData()).thenReturn(clobMetaData);
        Mockito.when(varcharResultSet.getMetaData()).thenReturn(varcharMetaData);
        Mockito.when(clobMetaData.getColumnCount()).thenReturn(1);
        Mockito.when(varcharMetaData.getColumnCount()).thenReturn(1);
        Mockito.when(clobMetaData.getColumnName(1)).thenReturn("CONTENT");
        Mockito.when(varcharMetaData.getColumnName(1)).thenReturn("CONTENT");
        Mockito.when(clobMetaData.getColumnType(1)).thenReturn(Types.CLOB);
        Mockito.when(varcharMetaData.getColumnType(1)).thenReturn(Types.VARCHAR);
        Mockito.when(varcharMetaData.getPrecision(1)).thenReturn(1024);
        TestColumnSupport support = new TestColumnSupport();

        SyncTableColumnSupport.TableColumnMetadata clobMetadata =
                support.readQueryColumnMetadata(connection, "CTP_CONTENT_ALL");
        SyncTableColumnSupport.TableColumnMetadata varcharMetadata =
                support.readQueryColumnMetadata(connection, "CTP_SUPERVISE_LOG");

        Assert.assertEquals(Integer.valueOf(Types.CLOB),
                clobMetadata.getColumnJdbcTypes().get("CONTENT"));
        Assert.assertEquals(Integer.valueOf(Types.VARCHAR),
                varcharMetadata.getColumnJdbcTypes().get("CONTENT"));
        Assert.assertEquals(Integer.valueOf(1024),
                varcharMetadata.getColumnSizes().get("CONTENT"));
    }
    /**
     * 虚拟实体参数源应按数据库列名读取写入值。
     */
    @Test
    public void entitySqlParameterSourceShouldReadColumnValue() {
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(100L);
        EntitySqlParameterSource parameterSource = new EntitySqlParameterSource(summary);

        Assert.assertTrue(parameterSource.hasValue("ID"));
        Assert.assertEquals(Long.valueOf(100L), parameterSource.getValue("ID"));
    }

/**
     * 表列支撑能力在业务表不存在时应返回明确失败。
     */
    @Test(expected = IllegalArgumentException.class)
    public void tableColumnSupportShouldFailWhenTableMissing() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource("jdbc:sqlite:target/wp13-column-missing.db");
        TestColumnSupport support = new TestColumnSupport();

        support.loadColumnNames(dataSource, "COL_SUMMARY_NOT_EXISTS");
    }

    /**
     * 表列支撑能力在列清单为空时应返回明确失败。
     */
    @Test(expected = IllegalArgumentException.class)
    public void tableColumnSupportShouldFailWhenColumnsEmpty() {
        new TestColumnSupport().requireColumn(Collections.<String>emptyList(), "ID");
    }

    /**
     * 表列支撑能力在 JDBC 元数据异常时应包装为读取失败。
     */
    @Test(expected = IllegalStateException.class)
    public void tableColumnSupportShouldWrapMetadataException() {
        TestColumnSupport support = new TestColumnSupport();

        support.loadColumnNames(new StubDataSource(), "COL_SUMMARY");
    }

    /**
     * 测试用表列支撑能力实现。
     */
    private static class TestColumnSupport implements SyncTableColumnSupport {

        /**
         * 保留默认列名读取行为。
         *
         * @param dataSource 数据源
         * @param tableName 业务表名
         * @return 真实列名集合
         */
        @Override
        public List<String> loadColumnNames(DataSource dataSource, String tableName) {
            return SyncTableColumnSupport.super.loadColumnNames(dataSource, tableName);
        }
    }
}
