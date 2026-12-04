package io.kkcoca.transfer.stage.sync;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.kkcoca.transfer.database.connection.DatabaseEnvironmentIdentity;
import io.kkcoca.transfer.database.connection.DatabaseIdentity;
import io.kkcoca.transfer.database.connection.DatabaseRole;
import io.kkcoca.transfer.database.datasource.RefreshableDataSource;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangeReason;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChanged;
import io.kkcoca.transfer.definition.TransferFilterOperator;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectFilter;
import io.kkcoca.transfer.test.StubDataSource;
import io.kkcoca.transfer.test.TestTransferRecord;
import org.junit.Assert;
import org.junit.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 默认数据转储同步读取器测试。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class DefaultSyncReaderTest {

    /** 同一Reader重复读取同一张表时只加载一次列元数据。 */
    @Test
    public void repeatedReadsShouldReuseColumnMetadata() {
        AtomicInteger metadataLoads = new AtomicInteger();
        DefaultSyncReader reader = metadataCountingReader(metadataLoads, 0L, false);

        SyncReadResult first = reader.read(metadataReadRequest());
        SyncReadResult second = reader.read(metadataReadRequest());

        Assert.assertFalse(first.hasFailure());
        Assert.assertFalse(second.hasFailure());
        Assert.assertEquals(1, metadataLoads.get());
    }

    /** 并发首次读取同一张表时只允许一个线程加载列元数据。 */
    @Test
    public void concurrentReadsShouldLoadColumnMetadataOnce() throws Exception {
        AtomicInteger metadataLoads = new AtomicInteger();
        DefaultSyncReader reader = metadataCountingReader(metadataLoads, 80L, false);
        ExecutorService executor = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<SyncReadResult>> futures = new ArrayList<Future<SyncReadResult>>();
        try {
            for (int index = 0; index < 8; index++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return reader.read(metadataReadRequest());
                }));
            }
            start.countDown();
            for (Future<SyncReadResult> future : futures) {
                SyncReadResult result = future.get(5, TimeUnit.SECONDS);
                Assert.assertFalse(result.getFailReason(), result.hasFailure());
            }
        } finally {
            executor.shutdownNow();
        }

        Assert.assertEquals(1, metadataLoads.get());
    }

    /** 元数据加载失败不能污染缓存，后续读取必须允许重新加载。 */
    @Test
    public void failedMetadataLoadShouldBeRetried() {
        AtomicInteger metadataLoads = new AtomicInteger();
        DefaultSyncReader reader = metadataCountingReader(metadataLoads, 0L, true);

        SyncReadResult first = reader.read(metadataReadRequest());
        SyncReadResult second = reader.read(metadataReadRequest());

        Assert.assertTrue(first.hasFailure());
        Assert.assertFalse(second.hasFailure());
        Assert.assertEquals(2, metadataLoads.get());
    }

    /** 主数据源target刷新后必须丢弃旧库的列元数据。 */
    @Test
    public void dataSourceRefreshShouldInvalidateColumnMetadata() {
        AtomicInteger metadataLoads = new AtomicInteger();
        RefreshableDataSource dataSource = new RefreshableDataSource(
                "sourceDataSource", new StubDataSource());
        DefaultSyncReader reader = metadataCountingReader(
                metadataLoads, 0L, false, dataSource);

        SyncReadResult first = reader.read(metadataReadRequest());
        dataSource.refresh(new StubDataSource());
        reader.onDatabaseEnvironmentChanged(sourceEnvironmentChanged());
        SyncReadResult second = reader.read(metadataReadRequest());

        Assert.assertFalse(first.hasFailure());
        Assert.assertFalse(second.hasFailure());
        Assert.assertEquals(2, metadataLoads.get());
    }

    /** 主数据源双向切换数据库类型后必须重新解析IN批次并重设统一Fetch Size。 */
    @Test
    public void dataSourceRefreshShouldResetInBatchSizeAndReapplyFetchSize() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        RefreshableDataSource dataSource = new RefreshableDataSource(
                "sourceDataSource", new StubDataSource());
        AtomicInteger databaseGeneration = new AtomicInteger();
        DatabaseResolver resolver = new DatabaseResolver() {
            @Override
            public DatabaseType resolve(DataSource ignored) {
                return databaseGeneration.get() % 2 == 0
                        ? DatabaseType.POSTGRESQL : DatabaseType.ORACLE;
            }
        };
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "OBJECT_ID"), dataSource, resolver);
        LinkedHashSet<Long> ids = new LinkedHashSet<Long>();
        for (long id = 1L; id <= 1501L; id++) {
            ids.add(Long.valueOf(id));
        }
        SyncReadRequest request = SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "OBJECT_ID", ids));

        Assert.assertFalse(reader.read(request).hasFailure());
        Assert.assertEquals(500, jdbcTemplate.getJdbcTemplate().getFetchSize());
        dataSource.refresh(new StubDataSource());
        databaseGeneration.incrementAndGet();
        reader.onDatabaseEnvironmentChanged(sourceEnvironmentChanged());
        Assert.assertFalse(reader.read(request).hasFailure());

        Assert.assertEquals(Arrays.asList(1501, 1000, 501), jdbcTemplate.getIdsParameterSizes());
        Assert.assertEquals(500, jdbcTemplate.getJdbcTemplate().getFetchSize());
        dataSource.refresh(new StubDataSource());
        databaseGeneration.incrementAndGet();
        reader.onDatabaseEnvironmentChanged(sourceEnvironmentChanged());
        Assert.assertFalse(reader.read(request).hasFailure());

        Assert.assertEquals(
                Arrays.asList(1501, 1000, 501, 1501), jdbcTemplate.getIdsParameterSizes());
        Assert.assertEquals(500, jdbcTemplate.getJdbcTemplate().getFetchSize());
    }

    private DatabaseEnvironmentChanged sourceEnvironmentChanged() {
        DatabaseEnvironmentIdentity identity = new DatabaseEnvironmentIdentity(
                DatabaseIdentity.from(null), DatabaseIdentity.from(null));
        return new DatabaseEnvironmentChanged(1L, identity, identity,
                EnumSet.of(DatabaseRole.SOURCE), DatabaseEnvironmentChangeReason.ACTIVATED);
    }

    /** Reader 应按显式配置的 IN 分片大小控制每次查询参数量。 */
    @Test
    public void inValuesShouldBeQueriedByConfiguredBatchSize() {
        assertQueryChunks(500, Arrays.asList(500));
        assertQueryChunks(501, Arrays.asList(500, 1));
        assertQueryChunks(1001, Arrays.asList(500, 500, 1));
    }

    /** 非法 IN 分片配置应回退到默认500。 */
    @Test
    public void invalidInBatchSizeShouldFallbackToDefault() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "OBJECT_ID", "MODULE_TYPE"), 0);
        LinkedHashSet<Long> ids = new LinkedHashSet<Long>();
        for (long id = 1L; id <= 501L; id++) {
            ids.add(Long.valueOf(id));
        }

        SyncReadResult result = reader.read(SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "ID", ids)));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(Arrays.asList(500, 1), jdbcTemplate.getIdsParameterSizes());
    }

    /** Reader应使用源库DatabaseType提供的推荐IN分片值。 */
    @Test
    public void databaseTypeShouldProvideRecommendedInBatchSize() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DatabaseResolver resolver = new DatabaseResolver() {
            @Override
            public DatabaseType resolve(DataSource dataSource) {
                return DatabaseType.ORACLE;
            }
        };
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "OBJECT_ID", "MODULE_TYPE"), resolver);
        LinkedHashSet<Long> ids = new LinkedHashSet<Long>();
        for (long id = 1L; id <= 1001L; id++) {
            ids.add(Long.valueOf(id));
        }

        SyncReadResult result = reader.read(SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "ID", ids)));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(Arrays.asList(1000, 1), jdbcTemplate.getIdsParameterSizes());
    }

    /** Oracle业务对象Reader应使用数据库能力声明的500行Fetch Size。 */
    @Test
    public void oracleReaderShouldUseRecommendedFetchSize() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "OBJECT_ID"), fixedDatabaseType(DatabaseType.ORACLE));

        SyncReadResult result = reader.read(metadataReadRequest());

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(500, jdbcTemplate.getJdbcTemplate().getFetchSize());
    }

    /** 显式IN批次大小不应阻止Oracle Reader应用推荐Fetch Size。 */
    @Test
    public void configuredInBatchSizeShouldStillApplyOracleFetchSize() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "OBJECT_ID"), 200, fixedDatabaseType(DatabaseType.ORACLE));

        SyncReadResult result = reader.read(metadataReadRequest());

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(500, jdbcTemplate.getJdbcTemplate().getFetchSize());
    }

    /** PostgreSQL业务对象Reader也应使用统一的500行Fetch Size。 */
    @Test
    public void postgresqlReaderShouldUseTransferFetchSize() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "OBJECT_ID"), fixedDatabaseType(DatabaseType.POSTGRESQL));

        SyncReadResult result = reader.read(metadataReadRequest());

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(500, jdbcTemplate.getJdbcTemplate().getFetchSize());
    }

    /**
     * 读取 SQL 应使用调用方数据库列、ID 范围和定义过滤条件。
     */
    @Test
    public void readShouldUseRequestColumnAndDefinitionFilters() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(11L);
        jdbcTemplate.setRows(Collections.singletonList(summary));
        DefaultSyncReader reader = newReader(jdbcTemplate);
        TransferObjectFilter filter = TransferObjectFilter.of("MODULE_TYPE", TransferFilterOperator.EQUAL, "1");
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class)
                .addFilter(filter);
        SyncRequest syncRequest = SyncRequest.of(1001L, "OBJECT_ID",
                new LinkedHashSet<Long>(Arrays.asList(11L, 12L)));

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertFalse(result.hasFailure());
        Assert.assertTrue(jdbcTemplate.getSql().startsWith("select ID,"));
        Assert.assertTrue(jdbcTemplate.getSql().contains(
                " from COL_SUMMARY where OBJECT_ID in (:ids) and MODULE_TYPE = :filter0"));
        Assert.assertFalse(jdbcTemplate.getSql().toLowerCase().contains("order by"));
        Assert.assertEquals(new LinkedHashSet<Long>(Arrays.asList(11L, 12L)), jdbcTemplate.getParameters().getValue("ids"));
        Assert.assertEquals(Types.BIGINT, jdbcTemplate.getParameters().getSqlType("ids"));
        Assert.assertEquals("1", jdbcTemplate.getParameters().getValue("filter0"));
        Assert.assertEquals(Types.SMALLINT, jdbcTemplate.getParameters().getSqlType("filter0"));
        Assert.assertEquals(Collections.singletonList(Long.valueOf(11L)), result.getObjectIds());
    }

    /** 数据库非规范列名必须按定义原样参与匹配，不允许从 Java 属性名推导。 */
    @Test
    public void readShouldUseExplicitLegacyDatabaseColumnWithoutNameConversion() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(11L);
        jdbcTemplate.setRows(Collections.singletonList(summary));
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "LEGACYOWNERID", "MODULE_TYPE"), 500);
        TransferObjectDefinition definition = TransferObjectDefinition.of(
                "TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        SyncRequest syncRequest = SyncRequest.of(1001L, "LEGACYOWNERID",
                new LinkedHashSet<Long>(Collections.singletonList(11L)));

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertTrue(jdbcTemplate.getSql().contains(
                " from COL_SUMMARY where LEGACYOWNERID in (:ids)"));
    }
    /** GBase 宽 VARCHAR 应投影为同长度 LVARCHAR，并保持原列别名。 */
    @Test
    public void gbaseWideVarcharShouldUseLvarcharReadProjection() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DatabaseResolver resolver = fixedDatabaseType(DatabaseType.GBASE);
        Map<String, Integer> types = new HashMap<String, Integer>();
        types.put("ID", Integer.valueOf(Types.BIGINT));
        types.put("PARAM0", Integer.valueOf(Types.VARCHAR));
        types.put("SHORT_VALUE", Integer.valueOf(Types.VARCHAR));
        Map<String, Integer> sizes = new HashMap<String, Integer>();
        sizes.put("PARAM0", Integer.valueOf(1024));
        sizes.put("SHORT_VALUE", Integer.valueOf(255));
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "PARAM0", "SHORT_VALUE"), types, sizes, resolver);

        SyncReadResult result = reader.read(SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "ID",
                        new LinkedHashSet<Long>(Collections.singletonList(11L)))));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals("select ID,cast(PARAM0 as lvarchar(1024)) as PARAM0,SHORT_VALUE "
                        + "from COL_SUMMARY where ID in (:ids)",
                jdbcTemplate.getSql());
    }

    /** GBase CLOB 应按小值 SUBSTR 快速路径和大值原始 CLOB 回退路径分流。 */
    @Test
    public void gbaseClobShouldUseSafeInlineAndFallbackQueries() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DatabaseResolver resolver = fixedDatabaseType(DatabaseType.GBASE);
        Map<String, Integer> types = new HashMap<String, Integer>();
        types.put("ID", Integer.valueOf(Types.BIGINT));
        types.put("PARAM0", Integer.valueOf(Types.VARCHAR));
        types.put("CONTENT", Integer.valueOf(Types.CLOB));
        Map<String, Integer> sizes = new HashMap<String, Integer>();
        sizes.put("PARAM0", Integer.valueOf(1024));
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "PARAM0", "CONTENT"), types, sizes, resolver);

        SyncReadResult result = reader.read(SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "ID",
                        new LinkedHashSet<Long>(Collections.singletonList(11L)))));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(2, jdbcTemplate.getQueryCount());
        Assert.assertEquals(Arrays.asList(1, 1), jdbcTemplate.getIdsParameterSizes());
        String inlineSql = jdbcTemplate.getSqls().get(0);
        Assert.assertTrue(inlineSql, inlineSql.contains("cast(PARAM0 as lvarchar(1024)) as PARAM0"));
        Assert.assertTrue(inlineSql, inlineSql.contains("substr(CONTENT,1,8000) as CONTENT"));
        Assert.assertTrue(inlineSql,
                inlineSql.contains("CONTENT is null or length(substr(CONTENT,1,8001)) <= 8000"));
        String fallbackSql = jdbcTemplate.getSqls().get(1);
        Assert.assertTrue(fallbackSql, fallbackSql.startsWith(
                "select ID,cast(PARAM0 as lvarchar(1024)) as PARAM0,CONTENT from COL_SUMMARY"));
        Assert.assertTrue(fallbackSql, fallbackSql.contains("and not ((CONTENT is null or "));
    }

    /** 未声明 CLOB 内联能力的数据库必须保持原单查询 SQL 不变。 */
    @Test
    public void nonGbaseClobShouldKeepOriginalSingleQuery() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DatabaseResolver resolver = new DatabaseResolver() {
            @Override
            public DatabaseType resolve(DataSource dataSource) {
                return DatabaseType.ORACLE;
            }
        };
        Map<String, Integer> types = new HashMap<String, Integer>();
        types.put("ID", Integer.valueOf(Types.BIGINT));
        types.put("CONTENT", Integer.valueOf(Types.CLOB));
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "CONTENT"), types, resolver);

        SyncReadResult result = reader.read(SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "ID",
                        new LinkedHashSet<Long>(Collections.singletonList(11L)))));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(1, jdbcTemplate.getQueryCount());
        Assert.assertEquals("select ID,CONTENT from COL_SUMMARY where ID in (:ids)",
                jdbcTemplate.getSql());
    }

    /**
     * 空 ids 应直接失败且不访问源库。
     */
    @Test
    public void emptyIdsShouldNotQueryDatabase() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        SyncRequest syncRequest = SyncRequest.of(1001L, "ID", Collections.<Long>emptySet());

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("同步过滤值不能为空"));
        Assert.assertEquals(0, jdbcTemplate.getQueryCount());
    }

    /**
     * 非法数据库过滤列名 应返回失败，避免动态字段注入 SQL。
     */
    @Test
    public void invalidFilterColumnShouldReturnFailure() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        SyncRequest syncRequest = SyncRequest.of(1001L, "id or 1=1",
                new LinkedHashSet<Long>(Collections.singletonList(11L)));

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("同步过滤字段非法"));
        Assert.assertEquals(0, jdbcTemplate.getQueryCount());
    }

    /**
     * 定义级过滤字段不存在时应返回过滤字段非法，避免错误信息降级为普通读取失败。
     */
    @Test
    public void invalidDefinitionFilterColumnShouldReturnFilterFieldFailure() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate);
        TransferObjectFilter filter = TransferObjectFilter.of("MISSING_COLUMN", TransferFilterOperator.EQUAL, "1");
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class)
                .addFilter(filter);
        SyncRequest syncRequest = SyncRequest.of(1001L, "ID",
                new LinkedHashSet<Long>(Collections.singletonList(11L)));

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("同步过滤字段非法"));
        Assert.assertEquals(0, jdbcTemplate.getQueryCount());
    }

    /**
     * 记录缺少 ID 时应读取失败，不允许静默丢弃对象 ID。
     */
    @Test
    public void missingIdShouldReturnReadFailure() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        jdbcTemplate.setRows(Collections.singletonList(new TestTransferRecord()));
        DefaultSyncReader reader = newReader(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        SyncRequest syncRequest = SyncRequest.of(1001L, "ID",
                new LinkedHashSet<Long>(Collections.singletonList(11L)));

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("读取失败"));
        Assert.assertEquals(1, jdbcTemplate.getQueryCount());
    }

    /**
     * ID 不是数字时应读取失败，不允许无 ID 降级同步。
     */
    @Test
    public void invalidIdValueShouldReturnReadFailure() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestTransferRecord summary = new TestTransferRecord();
        summary.set("ID", "abc");
        jdbcTemplate.setRows(Collections.singletonList(summary));
        DefaultSyncReader reader = newReader(jdbcTemplate);
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        SyncRequest syncRequest = SyncRequest.of(1001L, "ID",
                new LinkedHashSet<Long>(Collections.singletonList(11L)));

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("读取失败"));
        Assert.assertEquals(1, jdbcTemplate.getQueryCount());
    }

    /**
     * 查询为空时不应提前校验 ID 列。
     */
    @Test
    public void emptyQueryShouldNotRequireIdColumnBeforeQuery() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate, Collections.singletonList("OBJECT_ID"));
        TransferObjectDefinition definition = TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class);
        SyncRequest syncRequest = SyncRequest.of(1001L, "OBJECT_ID",
                new LinkedHashSet<Long>(Collections.singletonList(11L)));

        SyncReadResult result = reader.read(SyncReadRequest.of(definition, syncRequest));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(1, jdbcTemplate.getQueryCount());
    }

    /** Reader性能日志应记录成功读取的调用级分段和行物化数量。 */
    @Test
    public void readProfileShouldRecordSuccessfulReadSegments() throws Exception {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        ResultSetMetaData metaData = mock(ResultSetMetaData.class);
        when(metaData.getColumnCount()).thenReturn(1);
        when(metaData.getColumnLabel(1)).thenReturn("ID");
        when(metaData.getColumnType(1)).thenReturn(Types.BIGINT);
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getMetaData()).thenReturn(metaData);
        when(resultSet.getObject(1)).thenReturn(Long.valueOf(11L));
        jdbcTemplate.setResultSet(resultSet);
        DefaultSyncReader reader = newReader(jdbcTemplate, Collections.singletonList("ID"),
                fixedDatabaseType(DatabaseType.POSTGRESQL));

        Logger logger = readProfileLogger();
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = startAppender(logger);
        try {
            logger.setLevel(Level.DEBUG);
            SyncReadResult result = reader.read(SyncReadRequest.of(
                    TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                    SyncRequest.of(1001L, "ID",
                            new LinkedHashSet<Long>(Collections.singletonList(11L)))));

            Assert.assertFalse(result.getFailReason(), result.hasFailure());
            Assert.assertEquals(1, appender.list.size());
            String message = appender.list.get(0).getFormattedMessage();
            Assert.assertTrue(message, message.contains("READ_PROFILE objectType=TestTransferRecord"));
            Assert.assertTrue(message, message.contains("database=POSTGRESQL success=true"));
            Assert.assertTrue(message, message.contains(
                    "inputValues=1 records=1 projectionColumns=1 fetchSize=500"));
            Assert.assertTrue(message, message.contains("queries=1"));
            Assert.assertTrue(message, message.contains("rowMaterializeRows=1"));
            Assert.assertTrue(message, message.contains("queryOutsideMaterializeUs="));
            Assert.assertTrue(message, message.contains("jdbcQueryCpuUs="));
            Assert.assertTrue(message, message.contains("rowMaterializeCpuUs="));
            Assert.assertTrue(message, message.contains("queryOutsideCpuUs="));
            Assert.assertTrue(message, message.contains("queryOutsideNonCpuUs="));
            Assert.assertTrue(message, message.contains("totalThreadCpuUs="));
            Assert.assertTrue(message, message.contains("gcCountDelta="));
            Assert.assertTrue(message, message.contains("gcTimeMsDelta="));
            Assert.assertTrue(message, message.contains("heapUsedDeltaBytes="));
        } finally {
            stopAppender(logger, appender, previousLevel);
        }
    }

    /** Reader性能日志应在JDBC查询失败时仍输出失败调用和已发生的查询次数。 */
    @Test
    public void readProfileShouldFinishFailedRead() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        jdbcTemplate.setQueryFailure(new IllegalStateException("test query failure"));
        DefaultSyncReader reader = newReader(jdbcTemplate, Collections.singletonList("ID"),
                fixedDatabaseType(DatabaseType.POSTGRESQL));

        Logger logger = readProfileLogger();
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = startAppender(logger);
        try {
            logger.setLevel(Level.DEBUG);
            SyncReadResult result = reader.read(SyncReadRequest.of(
                    TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                    SyncRequest.of(1001L, "ID",
                            new LinkedHashSet<Long>(Collections.singletonList(11L)))));

            Assert.assertTrue(result.hasFailure());
            Assert.assertEquals(1, appender.list.size());
            String message = appender.list.get(0).getFormattedMessage();
            Assert.assertTrue(message, message.contains("success=false"));
            Assert.assertTrue(message, message.contains("records=0"));
            Assert.assertTrue(message, message.contains("queries=1"));
        } finally {
            stopAppender(logger, appender, previousLevel);
        }
    }

    /** 元数据读取失败时也必须记录已消耗的metadata时间。 */
    @Test
    public void readProfileShouldRecordMetadataTimeWhenMetadataFails() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = new DefaultSyncReader(
                jdbcTemplate, new StubDataSource(), fixedDatabaseType(DatabaseType.POSTGRESQL)) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource dataSource, String tableName) {
                try {
                    Thread.sleep(2L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("test metadata failure");
            }
        };

        Logger logger = readProfileLogger();
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = startAppender(logger);
        try {
            logger.setLevel(Level.DEBUG);
            SyncReadResult result = reader.read(SyncReadRequest.of(
                    TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                    SyncRequest.of(1001L, "ID",
                            new LinkedHashSet<Long>(Collections.singletonList(11L)))));

            Assert.assertTrue(result.hasFailure());
            Assert.assertEquals(1, appender.list.size());
            String message = appender.list.get(0).getFormattedMessage();
            Assert.assertTrue(message, metricValue(message, "metadataUs") > 0L);
            Assert.assertTrue(message, message.contains("projectionColumns=0"));
            Assert.assertTrue(message, message.contains("queries=0"));
        } finally {
            stopAppender(logger, appender, previousLevel);
        }
    }

    /** CLOB双查询应聚合为一条Reader调用日志并累计两次JDBC查询。 */
    @Test
    public void readProfileShouldAggregateMultipleQueries() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        Map<String, Integer> types = new HashMap<String, Integer>();
        types.put("ID", Integer.valueOf(Types.BIGINT));
        types.put("CONTENT", Integer.valueOf(Types.CLOB));
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "CONTENT"), types, fixedDatabaseType(DatabaseType.GBASE));

        Logger logger = readProfileLogger();
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = startAppender(logger);
        try {
            logger.setLevel(Level.DEBUG);
            SyncReadResult result = reader.read(SyncReadRequest.of(
                    TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                    SyncRequest.of(1001L, "ID",
                            new LinkedHashSet<Long>(Collections.singletonList(11L)))));

            Assert.assertFalse(result.getFailReason(), result.hasFailure());
            Assert.assertEquals(1, appender.list.size());
            String message = appender.list.get(0).getFormattedMessage();
            Assert.assertTrue(message, message.contains("queries=2"));
            Assert.assertEquals(2, jdbcTemplate.getQueryCount());
        } finally {
            stopAppender(logger, appender, previousLevel);
        }
    }

    /** 专用Logger关闭时正常读取不应输出性能日志。 */
    @Test
    public void readProfileShouldStaySilentWhenDisabled() {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        DefaultSyncReader reader = newReader(jdbcTemplate);
        Logger logger = readProfileLogger();
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = startAppender(logger);
        try {
            logger.setLevel(Level.OFF);
            SyncReadResult result = reader.read(SyncReadRequest.of(
                    TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                    SyncRequest.of(1001L, "ID",
                            new LinkedHashSet<Long>(Collections.singletonList(11L)))));

            Assert.assertFalse(result.getFailReason(), result.hasFailure());
            Assert.assertTrue(appender.list.isEmpty());
        } finally {
            stopAppender(logger, appender, previousLevel);
        }
    }

    /**
     * 测试命名参数 JDBC 模板。
     */
    private static class StubNamedParameterJdbcTemplate extends NamedParameterJdbcTemplate {

        /** 查询 SQL。 */
        private String sql;
        /** 按执行顺序记录的查询 SQL。 */
        private final List<String> sqls = new ArrayList<String>();
        /** 查询参数。 */
        private MapSqlParameterSource parameters;
        /** 查询次数。 */
        private int queryCount;
        /** 查询返回数据。 */
        private List<?> rows = Collections.emptyList();
        /** 可选真实RowMapper测试结果集。 */
        private ResultSet resultSet;
        /** 可选查询失败。 */
        private RuntimeException queryFailure;
        /** 每次查询的 IN 参数数量。 */
        private final List<Integer> idsParameterSizes = new ArrayList<Integer>();

        /**
         * 创建测试命名参数 JDBC 模板。
         */
        StubNamedParameterJdbcTemplate() {
            super(new StubDataSource());
        }

        /**
         * 执行测试查询。
         *
         * @param sql SQL
         * @param paramSource 参数
         * @param rowMapper 行映射器
         * @param <T> 结果类型
         * @return 查询结果
         */
        @SuppressWarnings("unchecked")
        @Override
        public synchronized <T> List<T> query(String sql, SqlParameterSource paramSource,
                RowMapper<T> rowMapper) {
            this.sql = sql;
            this.sqls.add(sql);
            this.parameters = (MapSqlParameterSource) paramSource;
            this.queryCount++;
            Object ids = this.parameters.getValue(DefaultSyncReader.IDS_PARAM_NAME);
            if (ids instanceof java.util.Collection) {
                idsParameterSizes.add(Integer.valueOf(((java.util.Collection<?>) ids).size()));
            }
            if (queryFailure != null) {
                throw queryFailure;
            }
            if (resultSet != null) {
                try {
                    return Collections.singletonList(rowMapper.mapRow(resultSet, 0));
                } catch (SQLException e) {
                    throw new IllegalStateException("测试RowMapper执行失败", e);
                }
            }
            return (List<T>) rows;
        }

        /**
         * 设置查询返回数据。
         *
         * @param rows 查询返回数据
         */
        void setRows(List<?> rows) { this.rows = rows; }

        void setResultSet(ResultSet resultSet) { this.resultSet = resultSet; }

        void setQueryFailure(RuntimeException queryFailure) { this.queryFailure = queryFailure; }

        /**
         * 获取查询 SQL。
         *
         * @return 查询 SQL
         */
        String getSql() { return sql; }

        List<String> getSqls() { return sqls; }

        /**
         * 获取查询参数。
         *
         * @return 查询参数
         */
        MapSqlParameterSource getParameters() { return parameters; }

        /**
         * 获取查询次数。
         *
         * @return 查询次数
         */
        int getQueryCount() { return queryCount; }

        List<Integer> getIdsParameterSizes() { return idsParameterSizes; }
    }

    private Logger readProfileLogger() {
        return (Logger) LoggerFactory.getLogger(
                DefaultSyncReader.class.getName() + ".readProfile");
    }

    private ListAppender<ILoggingEvent> startAppender(Logger logger) {
        ListAppender<ILoggingEvent> appender = new ListAppender<ILoggingEvent>();
        appender.setContext(logger.getLoggerContext());
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private void stopAppender(Logger logger, ListAppender<ILoggingEvent> appender,
            Level previousLevel) {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(previousLevel);
    }

    private long metricValue(String message, String metricName) {
        String prefix = metricName + "=";
        int valueStart = message.indexOf(prefix);
        Assert.assertTrue(message, valueStart >= 0);
        valueStart += prefix.length();
        int valueEnd = message.indexOf(' ', valueStart);
        String value = valueEnd < 0
                ? message.substring(valueStart) : message.substring(valueStart, valueEnd);
        return Long.parseLong(value);
    }

    /**
     * 创建带测试元数据的默认同步读取器。
     *
     * @param jdbcTemplate 测试 JDBC 模板
     * @return 默认同步读取器
     */
    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate) {
        return newReader(jdbcTemplate, Arrays.asList("ID", "OBJECT_ID", "MODULE_TYPE"));
    }

    private DefaultSyncReader metadataCountingReader(final AtomicInteger metadataLoads,
            final long loadDelayMillis, final boolean failFirstLoad) {
        return metadataCountingReader(
                metadataLoads, loadDelayMillis, failFirstLoad, new StubDataSource());
    }

    private DefaultSyncReader metadataCountingReader(final AtomicInteger metadataLoads,
            final long loadDelayMillis, final boolean failFirstLoad, DataSource dataSource) {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        return new DefaultSyncReader(jdbcTemplate, dataSource,
                DefaultSyncReader.DEFAULT_IN_BATCH_SIZE,
                fixedDatabaseType(DatabaseType.POSTGRESQL)) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource dataSource, String tableName) {
                int loadNumber = metadataLoads.incrementAndGet();
                if (loadDelayMillis > 0L) {
                    try {
                        Thread.sleep(loadDelayMillis);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("test metadata load interrupted", e);
                    }
                }
                if (failFirstLoad && loadNumber == 1) {
                    throw new IllegalStateException("test metadata load failure");
                }
                Map<String, Integer> types = new HashMap<String, Integer>();
                types.put("ID", Types.BIGINT);
                types.put("OBJECT_ID", Types.BIGINT);
                return new TableColumnMetadata(Arrays.asList("ID", "OBJECT_ID"), types);
            }
        };
    }

    private SyncReadRequest metadataReadRequest() {
        return SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "OBJECT_ID",
                        new LinkedHashSet<Long>(Collections.singletonList(11L))));
    }

    /**
     * 创建带指定测试元数据的默认同步读取器。
     *
     * @param jdbcTemplate 测试 JDBC 模板
     * @param columns 测试表列名集合
     * @return 默认同步读取器
     */
    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate, final List<String> columns) {
        return newReader(jdbcTemplate, columns, DefaultSyncReader.DEFAULT_IN_BATCH_SIZE);
    }

    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate,
            final List<String> columns, int inBatchSize) {
        return newReader(jdbcTemplate, columns, inBatchSize,
                fixedDatabaseType(DatabaseType.POSTGRESQL));
    }

    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate,
            final List<String> columns, int inBatchSize, DatabaseResolver databaseResolver) {
        return new DefaultSyncReader(
                jdbcTemplate, new StubDataSource(), inBatchSize, databaseResolver) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource dataSource, String tableName) {
                Map<String, Integer> types = new HashMap<String, Integer>();
                for (String column : columns) {
                    types.put(column.toUpperCase(), "MODULE_TYPE".equalsIgnoreCase(column)
                            ? Types.SMALLINT : Types.BIGINT);
                }
                return new TableColumnMetadata(columns, types);
            }
        };
    }

    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate,
            final List<String> columns, DatabaseResolver databaseResolver) {
        Map<String, Integer> types = new HashMap<String, Integer>();
        for (String column : columns) {
            types.put(column.toUpperCase(), "MODULE_TYPE".equalsIgnoreCase(column)
                    ? Types.SMALLINT : Types.BIGINT);
        }
        return newReader(jdbcTemplate, columns, types, databaseResolver);
    }

    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate,
            final List<String> columns, DataSource dataSource, DatabaseResolver databaseResolver) {
        Map<String, Integer> types = new HashMap<String, Integer>();
        for (String column : columns) {
            types.put(column.toUpperCase(), Types.BIGINT);
        }
        return new DefaultSyncReader(jdbcTemplate, dataSource, databaseResolver) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource ignored, String tableName) {
                return new TableColumnMetadata(columns, types);
            }
        };
    }

    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate,
            final List<String> columns, final Map<String, Integer> columnTypes,
            DatabaseResolver databaseResolver) {
        return newReader(jdbcTemplate, columns, columnTypes,
                Collections.<String, Integer>emptyMap(), databaseResolver);
    }

    private DefaultSyncReader newReader(StubNamedParameterJdbcTemplate jdbcTemplate,
            final List<String> columns, final Map<String, Integer> columnTypes,
            final Map<String, Integer> columnSizes, DatabaseResolver databaseResolver) {
        return new DefaultSyncReader(jdbcTemplate, new StubDataSource(), databaseResolver) {
            @Override
            public TableColumnMetadata loadColumnMetadata(DataSource dataSource, String tableName) {
                return new TableColumnMetadata(columns, columnTypes, columnSizes);
            }
        };
    }

    private DatabaseResolver fixedDatabaseType(final DatabaseType databaseType) {
        return new DatabaseResolver() {
            @Override
            public DatabaseType resolve(DataSource dataSource) {
                return databaseType;
            }
        };
    }

    private void assertQueryChunks(int valueCount, List<Integer> expectedChunkSizes) {
        StubNamedParameterJdbcTemplate jdbcTemplate = new StubNamedParameterJdbcTemplate();
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(11L);
        jdbcTemplate.setRows(Collections.singletonList(summary));
        DefaultSyncReader reader = newReader(jdbcTemplate,
                Arrays.asList("ID", "OBJECT_ID", "MODULE_TYPE"), 500);
        LinkedHashSet<Long> ids = new LinkedHashSet<Long>();
        for (long id = 1L; id <= valueCount; id++) {
            ids.add(Long.valueOf(id));
        }

        SyncReadResult result = reader.read(SyncReadRequest.of(
                TransferObjectDefinition.of("TestTransferRecord", "COL_SUMMARY", TestTransferRecord.class),
                SyncRequest.of(1001L, "ID", ids)));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(expectedChunkSizes.size(), jdbcTemplate.getQueryCount());
        Assert.assertEquals(expectedChunkSizes, jdbcTemplate.getIdsParameterSizes());
        Assert.assertEquals(expectedChunkSizes.size(), result.getReadCount());
    }
}
