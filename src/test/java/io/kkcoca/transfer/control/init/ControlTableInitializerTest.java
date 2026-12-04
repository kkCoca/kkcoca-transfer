package io.kkcoca.transfer.control.init;

import io.kkcoca.transfer.control.exception.ControlException;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 数据转储源库控制表初始化器单元测试。
 *
 * <p>测试 IF NOT EXISTS 逻辑。当前产品不存在控制表增量 ALTER 场景。
 * 使用 Mockito 模拟 JDBC metadata 和 SQL 执行行为。
 *
 * @author by AI.Coding
 * @date 2026-05-13
 */
public class ControlTableInitializerTest {

    /** 测试用初始化器。 */
    private ControlTableInitializer initializer;

    /** 模拟数据源。 */
    private DataSource mockDataSource;

    /** 模拟连接。 */
    private Connection mockConnection;

    /** 模拟元数据。 */
    private DatabaseMetaData mockMetaData;

    /** 模拟语句。 */
    private Statement mockStatement;

    /** 模拟表存在结果集。 */
    private ResultSet mockTableResultSet;

    /** 模拟索引存在结果集。 */
    private ResultSet mockIndexResultSet;

    @Before
    public void setUp() throws SQLException {
        initializer = new ControlTableInitializer();
        mockDataSource = mock(DataSource.class);
        mockConnection = mock(Connection.class);
        mockMetaData = mock(DatabaseMetaData.class);
        mockStatement = mock(Statement.class);
        mockTableResultSet = mock(ResultSet.class);
        mockIndexResultSet = mock(ResultSet.class);

        // 默认：JDBC URL 返回 MySQL（使 resolveControlScript 定位到 MYSQL_CONTROL.SQL）
        when(mockDataSource.getConnection()).thenReturn(mockConnection);
        when(mockConnection.getMetaData()).thenReturn(mockMetaData);
        when(mockMetaData.getURL()).thenReturn("jdbc:mysql://localhost:3306/test");
        when(mockConnection.createStatement()).thenReturn(mockStatement);
    }

    /**
     * 首次执行建表：所有表不存在时，所有 CREATE TABLE 和 CREATE INDEX 应全部执行。
     */
    @Test
    public void initializeShouldCreateAllTablesWhenNoneExist() throws SQLException {
        // 所有表不存在
        when(mockMetaData.getTables(isNull(), isNull(), anyString(), any(String[].class)))
                .thenReturn(mockTableResultSet);
        when(mockTableResultSet.next()).thenReturn(false);

        // 所有索引不存在
        when(mockMetaData.getIndexInfo(isNull(), isNull(), anyString(), anyBoolean(), anyBoolean()))
                .thenReturn(mockIndexResultSet);
        when(mockIndexResultSet.next()).thenReturn(false);

        initializer.setSourceDataSource(mockDataSource);
        initializer.initializeSourceControlTables();

        // 验证 4 张表和 6 个索引的 CREATE 语句被执行
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(mockStatement, org.mockito.Mockito.atLeast(10)).execute(sqlCaptor.capture());

        List<String> executedSqls = sqlCaptor.getAllValues();
        int createTableCount = 0;
        int createIndexCount = 0;
        for (String sql : executedSqls) {
            String upper = sql.trim().toUpperCase();
            if (upper.startsWith("CREATE TABLE")) {
                createTableCount++;
            } else if (upper.startsWith("CREATE INDEX")) {
                createIndexCount++;
            }
        }
        Assert.assertEquals(4, createTableCount);
        Assert.assertEquals(6, createIndexCount);
    }

    /**
     * 重复执行建表：所有表和索引已存在时，应跳过所有 CREATE 语句，不报错。
     */
    @Test
    public void initializeShouldSkipAllWhenTablesAndIndexesAlreadyExist() throws SQLException {
        // 所有表已存在
        when(mockMetaData.getTables(isNull(), isNull(), anyString(), any(String[].class)))
                .thenReturn(mockTableResultSet);
        when(mockTableResultSet.next()).thenReturn(true);

        // 所有索引已存在（返回包含 INDEX_NAME 列的结果集）
        when(mockMetaData.getIndexInfo(isNull(), isNull(), anyString(), anyBoolean(), anyBoolean()))
                .thenReturn(mockIndexResultSet);
        when(mockIndexResultSet.next()).thenReturn(true, true, true, true, true, true, false);
        when(mockIndexResultSet.getString("INDEX_NAME"))
                .thenReturn("IDX_DT_TASK_MODULE_STATUS", "IDX_DT_BATCH_TASK_STATUS",
                        "IDX_DT_BATCH_STATUS_CLAIM", "IDX_DT_ITEM_BATCH_OBJECT",
                        "IDX_DT_ITEM_TABLE_CLEAN",
                        "IDX_DT_INDEX_CONTROL_STATUS");

        initializer.setSourceDataSource(mockDataSource);
        initializer.initializeSourceControlTables();

        // 验证没有 CREATE 语句被执行
        verify(mockStatement, never()).execute(anyString());
    }

    /**
     * 表已存在但索引不存在时，应跳过建表但执行建索引。
     */
    @Test
    public void initializeShouldSkipTablesButCreateIndexesWhenOnlyTablesExist() throws SQLException {
        // 表已存在
        when(mockMetaData.getTables(isNull(), isNull(), anyString(), any(String[].class)))
                .thenReturn(mockTableResultSet);
        when(mockTableResultSet.next()).thenReturn(true);

        // 索引不存在
        when(mockMetaData.getIndexInfo(isNull(), isNull(), anyString(), anyBoolean(), anyBoolean()))
                .thenReturn(mockIndexResultSet);
        when(mockIndexResultSet.next()).thenReturn(false);

        initializer.setSourceDataSource(mockDataSource);
        initializer.initializeSourceControlTables();

        // 验证只有 CREATE INDEX 被执行，没有 CREATE TABLE
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(mockStatement, org.mockito.Mockito.atLeast(6)).execute(sqlCaptor.capture());

        List<String> executedSqls = sqlCaptor.getAllValues();
        int createTableCount = 0;
        int createIndexCount = 0;
        for (String sql : executedSqls) {
            String upper = sql.trim().toUpperCase();
            if (upper.startsWith("CREATE TABLE")) {
                createTableCount++;
            } else if (upper.startsWith("CREATE INDEX")) {
                createIndexCount++;
            }
        }
        Assert.assertEquals(0, createTableCount);
        Assert.assertEquals(6, createIndexCount);
    }


    /**
     * 建表执行失败时，应抛 ControlException。
     */
    @Test
    public void initializeShouldThrowExceptionWhenCreateTableFails() throws SQLException {
        // 表不存在
        when(mockMetaData.getTables(isNull(), isNull(), anyString(), any(String[].class)))
                .thenReturn(mockTableResultSet);
        when(mockTableResultSet.next()).thenReturn(false);

        // 索引不存在
        when(mockMetaData.getIndexInfo(isNull(), isNull(), anyString(), anyBoolean(), anyBoolean()))
                .thenReturn(mockIndexResultSet);
        when(mockIndexResultSet.next()).thenReturn(false);

        // SQL 执行失败
        when(mockStatement.execute(anyString())).thenThrow(new SQLException("模拟建表执行失败"));

        initializer.setSourceDataSource(mockDataSource);
        try {
            initializer.initializeSourceControlTables();
            Assert.fail("应抛出 ControlException");
        } catch (ControlException e) {
            // 预期异常
        }
    }

    /**
     * 正则提取 CREATE TABLE 语句中的表名。
     */
    @Test
    public void extractTableNameShouldMatchCreateTableStatement() {
        String sql = "CREATE TABLE DT_TRANSFER_TASK (ID BIGINT NOT NULL, PRIMARY KEY (ID))";
        String tableName = initializer.extractTableNameFromCreateTable(sql);
        Assert.assertEquals("DT_TRANSFER_TASK", tableName);
    }

    /**
     * 正则提取 CREATE INDEX 语句中的索引名和表名。
     */
    @Test
    public void extractIndexNameShouldMatchCreateIndexStatement() {
        String sql = "CREATE INDEX IDX_DT_TASK_MODULE_STATUS ON DT_TRANSFER_TASK(MODULE, STATUS, CREATE_TIME)";
        String[] names = initializer.extractIndexNameFromCreateIndex(sql);
        Assert.assertNotNull(names);
        Assert.assertEquals("IDX_DT_TASK_MODULE_STATUS", names[0]);
        Assert.assertEquals("DT_TRANSFER_TASK", names[1]);
    }

    /**
     * 非 CREATE TABLE 语句应返回 null。
     */
    @Test
    public void extractTableNameShouldReturnNullForNonCreateTable() {
        String sql = "CREATE INDEX IDX_TEST ON DT_TRANSFER_TASK(COL)";
        String tableName = initializer.extractTableNameFromCreateTable(sql);
        Assert.assertNull(tableName);
    }

    /**
     * 非 CREATE INDEX 语句应返回 null。
     */
    @Test
    public void extractIndexNameShouldReturnNullForNonCreateIndex() {
        String sql = "CREATE TABLE DT_TRANSFER_TASK (ID BIGINT NOT NULL)";
        String[] names = initializer.extractIndexNameFromCreateIndex(sql);
        Assert.assertNull(names);
    }

}
