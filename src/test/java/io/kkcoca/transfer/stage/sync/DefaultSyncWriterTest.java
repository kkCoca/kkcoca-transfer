package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.database.connection.DatabaseEnvironmentIdentity;
import io.kkcoca.transfer.database.connection.DatabaseIdentity;
import io.kkcoca.transfer.database.connection.DatabaseRole;
import io.kkcoca.transfer.database.datasource.RefreshableDataSource;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangeReason;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChanged;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.stage.sync.SyncTableColumnSupport.TableColumnMetadata;
import io.kkcoca.transfer.test.StubDataSource;
import io.kkcoca.transfer.test.TestTransferRecord;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 默认数据转储同步写入器测试。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class DefaultSyncWriterTest {

    /** 明确的 CLOB/BLOB 列应直接读取为脱离连接的 String/byte[]，避免传播 Locator。 */
    @Test
    public void entityRowMapperShouldReadLobValuesWithoutLocator() throws Exception {
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        ResultSetMetaData metaData = Mockito.mock(ResultSetMetaData.class);
        Mockito.when(resultSet.getMetaData()).thenReturn(metaData);
        Mockito.when(metaData.getColumnCount()).thenReturn(3);
        Mockito.when(metaData.getColumnLabel(1)).thenReturn("ID");
        Mockito.when(metaData.getColumnLabel(2)).thenReturn("WORKFLOW_RULE");
        Mockito.when(metaData.getColumnLabel(3)).thenReturn("CASEOBJECT");
        Mockito.when(metaData.getColumnType(1)).thenReturn(Types.BIGINT);
        Mockito.when(metaData.getColumnType(2)).thenReturn(Types.CLOB);
        Mockito.when(metaData.getColumnType(3)).thenReturn(Types.BLOB);
        Mockito.when(resultSet.getObject(1)).thenReturn(Long.valueOf(1L));
        Mockito.when(resultSet.getString(2)).thenReturn("中文CLOB");
        Mockito.when(resultSet.getBytes(3)).thenReturn(new byte[] { 1, 2, 3 });

        TestTransferRecord summary = new DefaultSyncWriter.EntityRowMapper<TestTransferRecord>(TestTransferRecord.class)
                .mapRow(resultSet, 0);

        Assert.assertEquals("中文CLOB", summary.get("WORKFLOW_RULE"));
        Assert.assertArrayEquals(new byte[] { 1, 2, 3 }, (byte[]) summary.get("CASEOBJECT"));
        Mockito.verify(resultSet, Mockito.never()).getObject(2);
        Mockito.verify(resultSet, Mockito.never()).getObject(3);
    }
    /**
     * 空记录应成功返回 0 写入且不访问数据库。
     */
    @Test
    public void emptyRecordsShouldReturnSuccessWithoutUpdate() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestDefaultSyncWriter writer = newWriter(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Collections.<TestTransferRecord>emptyList()));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(0, result.getWriteCount());
        Assert.assertEquals(0, jdbcTemplate.getBatchUpdateCount());
    }
    /**
     * 正常记录应按实体 SQL 写入目标库。
     */
    @Test
    public void recordsShouldBeWrittenSuccessfully() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestDefaultSyncWriter writer = newWriter(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord first = new TestTransferRecord();
        first.setId(1L);
        TestTransferRecord second = new TestTransferRecord();
        second.setId(2L);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Arrays.asList(first, second)));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(2, result.getWriteCount());
        Assert.assertEquals(1, writer.getPreparedBatchCount());
        Assert.assertTrue(writer.getPreparedSql().contains("insert into COL_SUMMARY"));
    }

    /** 所有数据库的Writer均应先按业务ID全量排序，再执行JDBC分片写入。 */
    @Test
    public void recordsShouldBeSortedByIdBeforeJdbcChunking() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestDefaultSyncWriter writer = new TestDefaultSyncWriter(
                jdbcTemplate, Collections.singletonList("ID"), 2);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord first = new TestTransferRecord();
        first.setId(20L);
        TestTransferRecord second = new TestTransferRecord();
        second.setId(-10L);
        TestTransferRecord third = new TestTransferRecord();
        third.setId(3L);
        List<TestTransferRecord> records = Arrays.asList(first, second, third);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, records));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(Arrays.asList(-10L, 3L, 20L), writer.getPreparedRecordIds());
        Assert.assertEquals(Arrays.asList(2, 1), writer.getPreparedBatchSizes());
        Assert.assertEquals(Arrays.asList(20L, -10L, 3L), Arrays.asList(
                records.get(0).getId(), records.get(1).getId(), records.get(2).getId()));
    }

    /**
     * 超过 JDBC 写入分片大小时，应拆成多个 PreparedStatement batch 且保持总写入计数。
     */
    @Test
    public void recordsShouldBeWrittenInConfiguredJdbcChunks() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestDefaultSyncWriter writer = new TestDefaultSyncWriter(jdbcTemplate, Collections.singletonList("ID"),
                DefaultSyncWriter.DEFAULT_JDBC_BATCH_SIZE);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        List<TestTransferRecord> records = new ArrayList<TestTransferRecord>();
        for (long id = 1L; id <= 12001L; id++) {
            TestTransferRecord summary = new TestTransferRecord();
            summary.setId(id);
            records.add(summary);
        }

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, records));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(12001, result.getWriteCount());
        Assert.assertEquals(3, writer.getPreparedBatchCount());
        Assert.assertEquals(Arrays.asList(5000, 5000, 2001), writer.getPreparedBatchSizes());
    }

    /**
     * JDBC 驱动返回 SUCCESS_NO_INFO 时，应按请求记录数计入写入成功。
     */
    @Test
    public void successNoInfoBatchCountsShouldBeCountedAsAttemptedRecords() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        jdbcTemplate.setSuccessNoInfo(true);
        TestDefaultSyncWriter writer = newWriter(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord first = new TestTransferRecord();
        first.setId(1L);
        TestTransferRecord second = new TestTransferRecord();
        second.setId(2L);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Arrays.asList(first, second)));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(2, result.getWriteCount());
    }

    /**
     * JDBC 驱动返回 EXECUTE_FAILED 时，应按写入失败处理，避免账本误记成功。
     */
    @Test
    public void executeFailedBatchCountsShouldReturnFailure() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        jdbcTemplate.setExecuteFailed(true);
        TestDefaultSyncWriter writer = newWriter(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Collections.singletonList(summary)));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("写入失败"));
    }

    /**
     * 写入异常应返回失败结果。
     */
    @Test
    public void writeExceptionShouldReturnFailure() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        jdbcTemplate.setFail(true);
        TestDefaultSyncWriter writer = newWriter(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Collections.singletonList(summary)));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("写入失败"));
    }

    /**
     * 未显式开启幂等写入时，重复主键仍应返回失败。
     */
    @Test
    public void duplicateKeyShouldFailByDefault() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        jdbcTemplate.setDuplicateKey(true);
        TestDefaultSyncWriter writer = newWriter(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Collections.singletonList(summary)));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("写入失败"));
    }

    /**
     * 显式开启幂等写入时，重复主键表示并发批次已写入同一共享对象，应按成功计数。
     */
    @Test
    public void duplicateKeyCanBeCountedAsSuccessWhenDefinitionAllowsIt() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        jdbcTemplate.setDuplicateKey(true);
        TestDefaultSyncWriter writer = newWriter(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("WfTempleteShadowXml", "WF_TEMPLETE_SHADOW_XML",
                TestTransferRecord.class).withDuplicateKeyAsSuccess();
        TestTransferRecord first = new TestTransferRecord();
        first.setId(20L);
        TestTransferRecord second = new TestTransferRecord();
        second.setId(-10L);
        TestTransferRecord third = new TestTransferRecord();
        third.setId(3L);

        SyncWriteResult result = writer.write(
                SyncWriteRequest.of(definition, Arrays.asList(first, second, third)));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(3, result.getWriteCount());
        Assert.assertEquals(3, jdbcTemplate.getBatchUpdateCount());
        Assert.assertEquals(Arrays.asList(-10L, 3L, 20L), jdbcTemplate.getNamedRecordIds());
    }

    /**
     * 写入记录缺少目标列参数时应返回失败结果。
     */
    @Test
    public void missingTargetColumnParameterShouldReturnFailure() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncWriter writer = newWriter(jdbcTemplate, Arrays.asList("ID", "CASE_ID"));
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);
        summary.setCaseId(11L);
        TestTransferRecord missingColumn = new TestTransferRecord();
        missingColumn.setId(2L);

        SyncWriteResult result = writer.write(
                SyncWriteRequest.of(definition, Arrays.asList(summary, missingColumn)));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("写入失败"));
    }

    /**
     * 真实 JDBC 表写入应完整保留列值和 null 值，避免 writer 实现切换后破坏外部行为。
     *
     * @throws Exception 测试失败时抛出
     */
    @Test
    public void recordsShouldPersistValuesWithRealJdbcTable() throws Exception {
        DataSource dataSource = createSqliteDataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("create table COL_SUMMARY(ID integer not null primary key, CASE_ID integer, SUBJECT varchar(255))");
        DefaultSyncWriter writer = new DefaultSyncWriter(dataSource);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord first = new TestTransferRecord();
        first.setId(1L);
        first.set("CASE_ID", 11L);
        first.set("SUBJECT", "first-summary");
        TestTransferRecord second = new TestTransferRecord();
        second.setId(2L);
        second.set("CASE_ID", null);
        second.set("SUBJECT", "second-summary");

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Arrays.asList(first, second)));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(2, result.getWriteCount());
        Assert.assertEquals(Integer.valueOf(2), jdbcTemplate.queryForObject("select count(1) from COL_SUMMARY", Integer.class));
        Assert.assertEquals(Long.valueOf(11L), Long.valueOf(jdbcTemplate.queryForObject(
                "select CASE_ID from COL_SUMMARY where ID = 1", Number.class).longValue()));
        Assert.assertEquals("first-summary", jdbcTemplate.queryForObject(
                "select SUBJECT from COL_SUMMARY where ID = 1", String.class));
        Assert.assertNull(jdbcTemplate.queryForObject("select CASE_ID from COL_SUMMARY where ID = 2", Object.class));
    }

    /** 普通非空字段保持驱动推断，NULL 使用目标列 JDBC 类型。 */
    @Test
    public void nullShouldUseTargetJdbcTypeWithoutChangingOrdinaryBinding() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.prepareStatement(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.executeBatch()).thenReturn(new int[] { 1 });
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        columnTypes.put("CASEOBJECT", Integer.valueOf(Types.LONGVARBINARY));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Arrays.asList("ID", "CASEOBJECT"), columnTypes);
        DefaultSyncWriter writer = new DefaultSyncWriter(dataSource) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return metadata;
            }
        };
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);
        summary.set("CASEOBJECT", null);

        SyncWriteResult result = writer.write(
                SyncWriteRequest.of(definition, Collections.singletonList(summary)));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(1, result.getWriteCount());
        Mockito.verify(statement).setObject(1, Long.valueOf(1L));
        Mockito.verify(statement).setNull(2, Types.LONGVARBINARY);
        Mockito.verify(statement).addBatch();
        Mockito.verify(statement).executeBatch();
    }

    /** GBase 小 CLOB 应使用普通字符串参数和服务端 CAST。 */
    @Test
    public void gbaseSmallClobShouldUseStringCastBinding() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        DatabaseMetaData databaseMetaData = Mockito.mock(DatabaseMetaData.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getMetaData()).thenReturn(databaseMetaData);
        Mockito.when(databaseMetaData.getURL()).thenReturn(
                "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:GBASEDBTSERVER=gbase");
        Mockito.when(connection.prepareStatement(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.executeBatch()).thenReturn(new int[] { 1, 1 });
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        columnTypes.put("CONTENT", Integer.valueOf(Types.CLOB));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Arrays.asList("ID", "CONTENT"), columnTypes);
        DefaultSyncWriter writer = new DefaultSyncWriter(dataSource, 5000, new DatabaseResolver()) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return metadata;
            }
        };
        String smallClob = "clob";
        TestTransferRecord smallRecord = new TestTransferRecord();
        smallRecord.setId(1L);
        smallRecord.set("CONTENT", smallClob);
        TestTransferRecord nullRecord = new TestTransferRecord();
        nullRecord.setId(2L);
        nullRecord.set("CONTENT", null);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                Arrays.asList(smallRecord, nullRecord)));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Mockito.verify(connection).prepareStatement(Mockito.argThat(
                sql -> sql.contains("CAST(? AS VARCHAR(32739))")));
        Mockito.verify(statement).setString(2, smallClob);
        Mockito.verify(statement).setNull(2, Types.VARCHAR);
        Mockito.verify(statement, Mockito.never()).setObject(2, smallClob, Types.CLOB);
    }

    /** GBase 大 CLOB 超过安全阈值时应回退 typed object 协议。 */
    @Test
    public void gbaseLargeClobShouldKeepTypedObjectBinding() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        DatabaseMetaData databaseMetaData = Mockito.mock(DatabaseMetaData.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getMetaData()).thenReturn(databaseMetaData);
        Mockito.when(databaseMetaData.getURL()).thenReturn(
                "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:GBASEDBTSERVER=gbase");
        Mockito.when(connection.prepareStatement(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.executeBatch()).thenReturn(new int[] { 1 });
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        columnTypes.put("CONTENT", Integer.valueOf(Types.CLOB));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Arrays.asList("ID", "CONTENT"), columnTypes);
        DefaultSyncWriter writer = new DefaultSyncWriter(dataSource, 5000, new DatabaseResolver()) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return metadata;
            }
        };
        String largeClob = String.join("", Collections.nCopies(8001, "x"));
        TestTransferRecord record = new TestTransferRecord();
        record.setId(1L);
        record.set("CONTENT", largeClob);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                Collections.singletonList(record)));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Mockito.verify(connection).prepareStatement(Mockito.argThat(sql -> !sql.contains("CAST(")));
        Mockito.verify(statement).setObject(2, largeClob, Types.CLOB);
        Mockito.verify(statement, Mockito.never()).setString(2, largeClob);
    }

    /** GBase LOB 表不区分值大小，统一使用保守的 100 条稳定上限。 */
    @Test
    public void gbaseLobTableShouldKeepOneHundredBatchSize() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        DatabaseMetaData databaseMetaData = Mockito.mock(DatabaseMetaData.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getMetaData()).thenReturn(databaseMetaData);
        Mockito.when(databaseMetaData.getURL()).thenReturn(
                "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:GBASEDBTSERVER=gbase");
        Mockito.when(connection.prepareStatement(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.executeBatch()).thenReturn(
                successfulCounts(100), successfulCounts(100), successfulCounts(50));
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        columnTypes.put("CONTENT", Integer.valueOf(Types.CLOB));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Arrays.asList("ID", "CONTENT"), columnTypes);
        DefaultSyncWriter writer = new DefaultSyncWriter(
                new NamedParameterJdbcTemplate(dataSource), dataSource, 5000, new DatabaseResolver()) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return metadata;
            }
        };
        List<TestTransferRecord> records = new ArrayList<TestTransferRecord>();
        for (int index = 0; index < 250; index++) {
            TestTransferRecord record = new TestTransferRecord();
            record.setId(Long.valueOf(index + 1L));
            record.set("CONTENT", "clob");
            records.add(record);
        }

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class), records));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(250, result.getWriteCount());
        Mockito.verify(connection, Mockito.times(3)).prepareStatement(Mockito.anyString());
        Mockito.verify(statement, Mockito.times(3)).executeBatch();
        Mockito.verify(statement, Mockito.times(3)).close();
        Mockito.verify(statement, Mockito.never()).clearBatch();
    }

    /** GBase 普通表应将单次 executeBatch 写入上限收敛到 250 条。 */
    @Test
    public void gbaseNonLobTableShouldCapJdbcBatchSizeAtTwoHundredAndFifty() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        DatabaseMetaData databaseMetaData = Mockito.mock(DatabaseMetaData.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getMetaData()).thenReturn(databaseMetaData);
        Mockito.when(databaseMetaData.getURL()).thenReturn(
                "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:GBASEDBTSERVER=gbase");
        Mockito.when(connection.prepareStatement(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.executeBatch()).thenReturn(
                successfulCounts(250), successfulCounts(250), successfulCounts(250),
                successfulCounts(250), successfulCounts(200));
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Collections.singletonList("ID"), columnTypes);
        DefaultSyncWriter writer = new DefaultSyncWriter(
                new NamedParameterJdbcTemplate(dataSource), dataSource, 5000, new DatabaseResolver()) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return metadata;
            }
        };
        List<TestTransferRecord> records = new ArrayList<TestTransferRecord>();
        for (int index = 0; index < 1200; index++) {
            TestTransferRecord record = new TestTransferRecord();
            record.setId(Long.valueOf(index + 1L));
            records.add(record);
        }

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class), records));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(1200, result.getWriteCount());
        Mockito.verify(connection, Mockito.times(5)).prepareStatement(Mockito.anyString());
        Mockito.verify(statement, Mockito.times(5)).executeBatch();
        Mockito.verify(statement, Mockito.times(5)).close();
        Mockito.verify(statement, Mockito.never()).clearBatch();
    }

    /** 数据库能力上限不应放大用户显式配置的较小 JDBC batch。 */
    @Test
    public void databaseCapabilityShouldNotIncreaseConfiguredJdbcBatchSize() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        DatabaseMetaData databaseMetaData = Mockito.mock(DatabaseMetaData.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.getMetaData()).thenReturn(databaseMetaData);
        Mockito.when(databaseMetaData.getURL()).thenReturn(
                "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:GBASEDBTSERVER=gbase");
        Mockito.when(connection.prepareStatement(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.executeBatch()).thenReturn(
                successfulCounts(50), successfulCounts(50), successfulCounts(20));
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Collections.singletonList("ID"), columnTypes);
        DefaultSyncWriter writer = new DefaultSyncWriter(
                new NamedParameterJdbcTemplate(dataSource), dataSource, 50, new DatabaseResolver()) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return metadata;
            }
        };
        List<TestTransferRecord> records = new ArrayList<TestTransferRecord>();
        for (int index = 0; index < 120; index++) {
            TestTransferRecord record = new TestTransferRecord();
            record.setId(Long.valueOf(index + 1L));
            records.add(record);
        }

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class), records));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(120, result.getWriteCount());
        Mockito.verify(connection, Mockito.times(3)).prepareStatement(Mockito.anyString());
        Mockito.verify(statement, Mockito.times(3)).executeBatch();
        Mockito.verify(statement, Mockito.times(3)).close();
        Mockito.verify(statement, Mockito.never()).clearBatch();
    }

    /** 可刷新数据源切换数据库后，Writer 应按当前连接重新加载批次和 CLOB 绑定能力。 */
    @Test
    public void refreshableDataSourceShouldReloadWriterCapabilities() throws Exception {
        DataSource gbaseDataSource = Mockito.mock(DataSource.class);
        Connection gbaseConnection = Mockito.mock(Connection.class);
        DatabaseMetaData gbaseMetaData = Mockito.mock(DatabaseMetaData.class);
        PreparedStatement gbaseStatement = Mockito.mock(PreparedStatement.class);
        Mockito.when(gbaseDataSource.getConnection()).thenReturn(gbaseConnection);
        Mockito.when(gbaseConnection.getMetaData()).thenReturn(gbaseMetaData);
        Mockito.when(gbaseMetaData.getURL()).thenReturn(
                "jdbc:gbasedbt-sqli://localhost:9088/datatransfer:GBASEDBTSERVER=gbase");
        Mockito.when(gbaseConnection.prepareStatement(Mockito.anyString())).thenReturn(gbaseStatement);
        Mockito.when(gbaseStatement.executeBatch()).thenReturn(
                successfulCounts(100), successfulCounts(100), successfulCounts(50),
                successfulCounts(100), successfulCounts(100), successfulCounts(50));

        DataSource oracleDataSource = Mockito.mock(DataSource.class);
        Connection oracleConnection = Mockito.mock(Connection.class);
        DatabaseMetaData oracleMetaData = Mockito.mock(DatabaseMetaData.class);
        PreparedStatement oracleStatement = Mockito.mock(PreparedStatement.class);
        Mockito.when(oracleDataSource.getConnection()).thenReturn(oracleConnection);
        Mockito.when(oracleConnection.getMetaData()).thenReturn(oracleMetaData);
        Mockito.when(oracleMetaData.getURL()).thenReturn("jdbc:oracle:thin:@localhost:1521/orcl");
        Mockito.when(oracleConnection.prepareStatement(Mockito.anyString())).thenReturn(oracleStatement);
        Mockito.when(oracleStatement.executeBatch()).thenReturn(successfulCounts(250));

        RefreshableDataSource refreshableDataSource =
                new RefreshableDataSource("targetDataSource", gbaseDataSource);
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        columnTypes.put("CONTENT", Integer.valueOf(Types.CLOB));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Arrays.asList("ID", "CONTENT"), columnTypes);
        AtomicInteger metadataLoads = new AtomicInteger();
        DefaultSyncWriter writer = new DefaultSyncWriter(
                refreshableDataSource, 5000, new DatabaseResolver()) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                metadataLoads.incrementAndGet();
                return metadata;
            }
        };
        List<TestTransferRecord> records = new ArrayList<TestTransferRecord>();
        for (int index = 0; index < 250; index++) {
            TestTransferRecord record = new TestTransferRecord();
            record.setId(Long.valueOf(index + 1L));
            record.set("CONTENT", "clob");
            records.add(record);
        }

        SyncWriteResult gbaseResult = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class), records));
        refreshableDataSource.refresh(oracleDataSource);
        writer.onDatabaseEnvironmentChanged(archiveEnvironmentChanged());
        SyncWriteResult oracleResult = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class), records));
        refreshableDataSource.refresh(gbaseDataSource);
        writer.onDatabaseEnvironmentChanged(archiveEnvironmentChanged());
        SyncWriteResult gbaseAgainResult = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class), records));

        Assert.assertFalse(gbaseResult.getFailReason(), gbaseResult.hasFailure());
        Assert.assertEquals(250, gbaseResult.getWriteCount());
        Assert.assertFalse(oracleResult.getFailReason(), oracleResult.hasFailure());
        Assert.assertEquals(250, oracleResult.getWriteCount());
        Assert.assertFalse(gbaseAgainResult.getFailReason(), gbaseAgainResult.hasFailure());
        Assert.assertEquals(250, gbaseAgainResult.getWriteCount());
        Assert.assertEquals(3, metadataLoads.get());
        Mockito.verify(gbaseConnection, Mockito.times(6)).prepareStatement(Mockito.argThat(
                sql -> sql.contains("CAST(? AS VARCHAR(32739))")));
        Mockito.verify(gbaseStatement, Mockito.times(6)).executeBatch();
        Mockito.verify(gbaseStatement, Mockito.times(500)).setString(2, "clob");
        Mockito.verify(gbaseStatement, Mockito.never()).setCharacterStream(
                Mockito.eq(2), Mockito.any(java.io.Reader.class), Mockito.anyInt());
        Mockito.verify(gbaseStatement, Mockito.never()).setObject(2, "clob", Types.CLOB);
        Mockito.verify(oracleConnection).prepareStatement(Mockito.anyString());
        Mockito.verify(oracleStatement).executeBatch();
        Mockito.verify(oracleStatement, Mockito.times(250)).setCharacterStream(
                Mockito.eq(2), Mockito.any(java.io.Reader.class), Mockito.eq(4));
        Mockito.verify(oracleStatement, Mockito.never()).setObject(2, "clob", Types.CLOB);
    }

    private DatabaseEnvironmentChanged archiveEnvironmentChanged() {
        DatabaseEnvironmentIdentity identity = new DatabaseEnvironmentIdentity(
                DatabaseIdentity.from(null), DatabaseIdentity.from(null));
        return new DatabaseEnvironmentChanged(1L, identity, identity,
                EnumSet.of(DatabaseRole.TARGET), DatabaseEnvironmentChangeReason.ACTIVATED);
    }

    /** CLOB、NCLOB、BLOB 应分别使用对应的 JDBC 流接口绑定。 */
    @Test
    public void lobValuesShouldUseDedicatedStreamBindings() throws Exception {
        DataSource dataSource = Mockito.mock(DataSource.class);
        Connection connection = Mockito.mock(Connection.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        Mockito.when(dataSource.getConnection()).thenReturn(connection);
        Mockito.when(connection.prepareStatement(Mockito.anyString())).thenReturn(statement);
        Mockito.when(statement.executeBatch()).thenReturn(new int[] { 1 });
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        columnTypes.put("ID", Integer.valueOf(Types.BIGINT));
        columnTypes.put("CLOB_VALUE", Integer.valueOf(Types.CLOB));
        columnTypes.put("NCLOB_VALUE", Integer.valueOf(Types.NCLOB));
        columnTypes.put("BLOB_VALUE", Integer.valueOf(Types.BLOB));
        final TableColumnMetadata metadata = new TableColumnMetadata(
                Arrays.asList("ID", "CLOB_VALUE", "NCLOB_VALUE", "BLOB_VALUE"), columnTypes);
        DefaultSyncWriter writer = new DefaultSyncWriter(dataSource) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return metadata;
            }
        };
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);
        summary.set("CLOB_VALUE", "clob");
        summary.set("NCLOB_VALUE", "nclob");
        summary.set("BLOB_VALUE", new byte[] { 1, 2, 3 });

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                Collections.singletonList(summary)));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Mockito.verify(statement).setObject(1, Long.valueOf(1L));
        Mockito.verify(statement).setCharacterStream(
                Mockito.eq(2), Mockito.any(java.io.Reader.class), Mockito.eq(4));
        Mockito.verify(statement).setNCharacterStream(
                Mockito.eq(3), Mockito.any(java.io.Reader.class), Mockito.eq(5L));
        Mockito.verify(statement).setBinaryStream(
                Mockito.eq(4), Mockito.any(java.io.InputStream.class), Mockito.eq(3));
    }


    /**
     * 异构目标表的额外可空字段不在来源实体中时，INSERT 应只写两侧共有列。
     *
     * @throws Exception 测试失败时抛出
     */
    @Test
    public void targetNullableExtraColumnShouldBeOmitted() throws Exception {
        DataSource dataSource = createSqliteDataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("create table COL_SUMMARY("
                + "ID integer not null primary key, DEADLINE_DATETIME timestamp null)");
        DefaultSyncWriter writer = new DefaultSyncWriter(dataSource);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);

        SyncWriteResult result = writer.write(
                SyncWriteRequest.of(definition, Collections.singletonList(summary)));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(Integer.valueOf(1),
                jdbcTemplate.queryForObject("select count(1) from COL_SUMMARY", Integer.class));
    }

    /**
     * 真实 JDBC 表存在实体缺失列时应返回失败，且不能写入部分数据。
     *
     * @throws Exception 测试失败时抛出
     */
    @Test
    public void missingColumnShouldFailAndKeepRealJdbcTableEmpty() throws Exception {
        DataSource dataSource = createSqliteDataSource();
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("create table COL_SUMMARY(ID integer not null primary key, CASE_ID integer not null)");
        DefaultSyncWriter writer = new DefaultSyncWriter(dataSource);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(1L);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(definition, Collections.singletonList(summary)));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("写入失败"));
        Assert.assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(1) from COL_SUMMARY", Integer.class));
    }

    /** 创建指定长度的 JDBC 成功计数。 */
    private int[] successfulCounts(int size) {
        int[] counts = new int[size];
        Arrays.fill(counts, 1);
        return counts;
    }

    /**
     * 创建独立 SQLite 文件库数据源，供 writer 黑盒测试使用。
     *
     * @return SQLite 数据源
     * @throws IOException 临时库文件创建失败时抛出
     */
    private DataSource createSqliteDataSource() throws IOException {
        File databaseFile = File.createTempFile("default-sync-writer-", ".db");
        databaseFile.deleteOnExit();
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:" + databaseFile.getAbsolutePath().replace('\\', '/'));
        return dataSource;
    }

    /**
     * 测试命名参数 JDBC 模板。
     */
    private static class StubNamedParameterJdbcTemplate extends NamedParameterJdbcTemplate {

        /** 执行 SQL。 */
        private String sql;
        /** 批量更新次数。 */
        private int batchUpdateCount;
        /** 是否失败。 */
        private boolean fail;
        /** 是否模拟重复主键。 */
        private boolean duplicateKey;
        /** 是否模拟 JDBC 成功但无影响行数。 */
        private boolean successNoInfo;
        /** 是否模拟 JDBC 批量项失败。 */
        private boolean executeFailed;
        /** 命名参数兼容路径实际接收的业务ID顺序。 */
        private final List<Long> namedRecordIds = new ArrayList<Long>();

        /**
         * 创建测试命名参数 JDBC 模板。
         */
        StubNamedParameterJdbcTemplate() {
            super(new StubDataSource());
        }

        /**
         * 执行测试批量更新。
         *
         * @param sql SQL
         * @param batchArgs 批量参数
         * @return 批量影响行数
         */
        @Override
        public int[] batchUpdate(String sql, SqlParameterSource[] batchArgs) {
            this.sql = sql;
            batchUpdateCount++;
            for (SqlParameterSource batchArg : batchArgs) {
                if (sql.contains(":ID")) {
                    namedRecordIds.add(((Number) batchArg.getValue("ID")).longValue());
                }
            }
            if (fail) {
                throw new IllegalStateException("failed");
            }
            if (duplicateKey) {
                throw new DuplicateKeyException("duplicate");
            }
            // 测试命名参数绑定是否能从虚拟实体中取到目标列值。
            for (SqlParameterSource batchArg : batchArgs) {
                if (sql.contains(":ID")) {
                    Object value = batchArg.getValue("ID");
                    Assert.assertEquals(Objects.isNull(value) ? Types.BIGINT : SqlParameterSource.TYPE_UNKNOWN,
                            batchArg.getSqlType("ID"));
                }
                if (sql.contains(":CASE_ID")) {
                    Object value = batchArg.getValue("CASE_ID");
                    Assert.assertEquals(Objects.isNull(value) ? Types.BIGINT : SqlParameterSource.TYPE_UNKNOWN,
                            batchArg.getSqlType("CASE_ID"));
                }
            }
            int[] results = new int[batchArgs.length];
            if (executeFailed) {
                Arrays.fill(results, Statement.EXECUTE_FAILED);
                return results;
            }
            if (successNoInfo) {
                Arrays.fill(results, Statement.SUCCESS_NO_INFO);
                return results;
            }
            Arrays.fill(results, 1);
            return results;
        }

        /**
         * 获取执行 SQL。
         *
         * @return 执行 SQL
         */
        String getSql() { return sql; }

        /**
         * 获取批量更新次数。
         *
         * @return 批量更新次数
         */
        int getBatchUpdateCount() { return batchUpdateCount; }

        /** 获取命名参数兼容路径实际接收的业务ID顺序。 */
        List<Long> getNamedRecordIds() { return namedRecordIds; }

        /**
         * 设置是否失败。
         *
         * @param fail 是否失败
         */
        void setFail(boolean fail) { this.fail = fail; }

        /**
         * 设置是否模拟重复主键。
         *
         * @param duplicateKey 是否模拟重复主键
         */
        void setDuplicateKey(boolean duplicateKey) { this.duplicateKey = duplicateKey; }

        /**
         * 设置是否模拟成功但无影响行数。
         *
         * @param successNoInfo 是否模拟成功但无影响行数
         */
        void setSuccessNoInfo(boolean successNoInfo) { this.successNoInfo = successNoInfo; }

        /**
         * 设置是否模拟批量项失败。
         *
         * @param executeFailed 是否模拟批量项失败
         */
        void setExecuteFailed(boolean executeFailed) { this.executeFailed = executeFailed; }

        /** 判断是否模拟失败。 */
        boolean isFail() { return fail; }

        /** 判断是否模拟重复主键。 */
        boolean isDuplicateKey() { return duplicateKey; }

        /** 判断是否模拟成功但无影响行数。 */
        boolean isSuccessNoInfo() { return successNoInfo; }

        /** 判断是否模拟批量项失败。 */
        boolean isExecuteFailed() { return executeFailed; }
    }

    /**
     * 创建带测试元数据的默认同步写入器。
     *
     * @param jdbcTemplate 测试 JDBC 模板
     * @return 默认同步写入器
     */
    private TestDefaultSyncWriter newWriter(StubNamedParameterJdbcTemplate jdbcTemplate) {
        return newWriter(jdbcTemplate, Collections.singletonList("ID"));
    }

    /**
     * 创建带指定测试元数据的默认同步写入器。
     *
     * @param jdbcTemplate 测试 JDBC 模板
     * @param columns 测试表列名集合
     * @return 默认同步写入器
     */
    private TestDefaultSyncWriter newWriter(StubNamedParameterJdbcTemplate jdbcTemplate, final List<String> columns) {
        return new TestDefaultSyncWriter(jdbcTemplate, columns);
    }

    /**
     * 测试 PreparedStatement 主路径 writer。
     */
    private static class TestDefaultSyncWriter extends DefaultSyncWriter {

        /** 测试命名参数 JDBC 模板。 */
        private final StubNamedParameterJdbcTemplate jdbcTemplate;
        /** 测试目标表列元数据。 */
        private final TableColumnMetadata metadata;
        /** PreparedStatement SQL。 */
        private String preparedSql;
        /** PreparedStatement 批量执行次数。 */
        private int preparedBatchCount;
        /** 每次 PreparedStatement batch 的记录数。 */
        private final List<Integer> preparedBatchSizes = new ArrayList<Integer>();
        /** PreparedStatement 实际接收的业务ID顺序。 */
        private final List<Long> preparedRecordIds = new ArrayList<Long>();

        /**
         * 创建测试 PreparedStatement writer。
         *
         * @param jdbcTemplate 测试命名参数 JDBC 模板
         * @param columns 测试列名集合
         */
        private TestDefaultSyncWriter(StubNamedParameterJdbcTemplate jdbcTemplate, List<String> columns) {
            this(jdbcTemplate, columns, DefaultSyncWriter.DEFAULT_JDBC_BATCH_SIZE);
        }

        /**
         * 创建测试 PreparedStatement writer。
         *
         * @param jdbcTemplate 测试命名参数 JDBC 模板
         * @param columns 测试列名集合
         * @param jdbcBatchSize JDBC 写入内部分片大小
         */
        private TestDefaultSyncWriter(StubNamedParameterJdbcTemplate jdbcTemplate, List<String> columns,
                int jdbcBatchSize) {
            super(jdbcTemplate, new StubDataSource(), jdbcBatchSize);
            this.jdbcTemplate = jdbcTemplate;
            Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
            for (String column : columns) {
                columnTypes.put(column.toUpperCase(), Integer.valueOf(Types.BIGINT));
            }
            this.metadata = new TableColumnMetadata(columns, columnTypes);
        }

        /** {@inheritDoc} */
        @Override
        public TableColumnMetadata loadColumnMetadata(DataSource dataSource, String tableName) {
            return metadata;
        }

        /** {@inheritDoc} */
        @Override
        protected int[] executePreparedBatch(Connection connection, String insertSql,
                TableColumnMetadata metadata,
                List<? extends io.kkcoca.transfer.definition.TransferRecord> records,
                DatabaseType databaseType) {
            this.preparedSql = insertSql;
            this.preparedBatchCount++;
            this.preparedBatchSizes.add(records.size());
            if (jdbcTemplate.isFail()) {
                throw new IllegalStateException("failed");
            }
            if (jdbcTemplate.isDuplicateKey()) {
                throw new DuplicateKeyException("duplicate");
            }
            for (io.kkcoca.transfer.definition.TransferRecord record : records) {
                preparedRecordIds.add(record.getId());
                List<String> columns = metadata.getColumnNames();
                for (String column : columns) {
                    if (!record.contains(column)) {
                        throw new IllegalArgumentException("虚拟实体缺少写入列：" + column);
                    }
                    record.get(column);
                }
            }
            int[] results = new int[records.size()];
            if (jdbcTemplate.isExecuteFailed()) {
                Arrays.fill(results, Statement.EXECUTE_FAILED);
                return results;
            }
            if (jdbcTemplate.isSuccessNoInfo()) {
                Arrays.fill(results, Statement.SUCCESS_NO_INFO);
                return results;
            }
            Arrays.fill(results, 1);
            return results;
        }

        /** 获取 PreparedStatement SQL。 */
        private String getPreparedSql() { return preparedSql; }

        /** 获取 PreparedStatement 批量执行次数。 */
        private int getPreparedBatchCount() { return preparedBatchCount; }

        /** 获取每次 PreparedStatement batch 的记录数。 */
        private List<Integer> getPreparedBatchSizes() { return preparedBatchSizes; }

        /** 获取PreparedStatement实际接收的业务ID顺序。 */
        private List<Long> getPreparedRecordIds() { return preparedRecordIds; }
    }

}
