package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.database.connection.DatabaseRole;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChanged;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangedListener;
import io.kkcoca.transfer.definition.TransferFilterOperator;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectFilter;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.sync.DefaultSyncWriter.EntityRowMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadMXBean;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 默认数据转储同步读取器，按调用方字段和值集合从源库读取对象数据。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class DefaultSyncReader implements SyncReader, SyncTableColumnSupport, DatabaseEnvironmentChangedListener {

    /** 读取范围命名参数。 */
    public static final String IDS_PARAM_NAME = "ids";
    /** 定义过滤命名参数前缀。 */
    public static final String FILTER_PARAM_PREFIX = "filter";
    /** 默认单次 IN 查询值数量。 */
    public static final int DEFAULT_IN_BATCH_SIZE = 500;
    /** 源库命名参数 JDBC 模板。 */
    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    /** 源库数据源，用于读取业务表列名。 */
    private final DataSource dataSource;
    /** 数据库类型解析器，用于按当前源库选择读取能力。 */
    private final DatabaseResolver databaseResolver;
    /** 单次 IN 查询允许的最大过滤值数量，null表示尚未按数据库类型解析。 */
    private volatile Integer inBatchSize;
    /** 数据库环境切换后是否需要重新解析推荐IN查询批次大小。 */
    private final boolean databaseDerivedInBatchSize;
    /** 同步 SQL 生成器。 */
    private final SyncSqlProvider sqlProvider = new SyncSqlProvider();
    /** 当前主数据源按规范化表名缓存的不可变列元数据。 */
    private final ConcurrentMap<String, TableColumnMetadata> columnMetadataCache =
            new ConcurrentHashMap<String, TableColumnMetadata>();

    /**
     * 创建默认同步读取器。
     *
     * @param sourceDataSource 源库数据源
     */
    public DefaultSyncReader(DataSource sourceDataSource) {
        this(new NamedParameterJdbcTemplate(sourceDataSource), sourceDataSource, new DatabaseResolver());
    }

    /**
     * 创建带 IN 查询分片大小的默认同步读取器。
     *
     * @param sourceDataSource 源库数据源
     * @param inBatchSize 单次 IN 查询值数量
     */
    public DefaultSyncReader(DataSource sourceDataSource, int inBatchSize) {
        this(new NamedParameterJdbcTemplate(sourceDataSource), sourceDataSource, inBatchSize,
                new DatabaseResolver());
    }

    /**
     * 创建按数据库类型推荐值控制IN查询的默认同步读取器。
     *
     * @param sourceDataSource 源库数据源
     * @param databaseResolver 数据库类型解析器
     */
    public DefaultSyncReader(DataSource sourceDataSource, DatabaseResolver databaseResolver) {
        this(new NamedParameterJdbcTemplate(sourceDataSource), sourceDataSource, databaseResolver);
    }

    /**
     * 创建默认同步读取器。
     *
     * @param namedParameterJdbcTemplate 源库命名参数 JDBC 模板
     * @param dataSource 源库数据源
     */
    public DefaultSyncReader(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource) {
        this(namedParameterJdbcTemplate, dataSource, new DatabaseResolver());
    }

    /**
     * 创建带 IN 查询分片大小的默认同步读取器。
     *
     * @param namedParameterJdbcTemplate 源库命名参数 JDBC 模板
     * @param dataSource 源库数据源
     * @param inBatchSize 单次 IN 查询值数量
     */
    DefaultSyncReader(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource,
            int inBatchSize) {
        this(namedParameterJdbcTemplate, dataSource, inBatchSize, new DatabaseResolver());
    }

    DefaultSyncReader(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource,
            int inBatchSize, DatabaseResolver databaseResolver) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.dataSource = dataSource;
        this.databaseResolver = Objects.isNull(databaseResolver)
                ? new DatabaseResolver() : databaseResolver;
        this.inBatchSize = Integer.valueOf(inBatchSize > 0 ? inBatchSize : DEFAULT_IN_BATCH_SIZE);
        this.databaseDerivedInBatchSize = false;
    }

    DefaultSyncReader(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource,
            DatabaseResolver databaseResolver) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.dataSource = dataSource;
        this.databaseResolver = Objects.isNull(databaseResolver) ? new DatabaseResolver() : databaseResolver;
        this.inBatchSize = null;
        this.databaseDerivedInBatchSize = true;
    }

    /**
     * 按同步读取请求读取源库数据。
     *
     * @param request 同步读取请求
     * @return 同步读取结果
     */
    @Override
    public SyncReadResult read(SyncReadRequest request) {
        String validationError = validate(request);
        if (StringUtils.hasText(validationError)) {
            return SyncReadResult.failure(validationError);
        }
        TransferObjectDefinition<?> definition = request.getDefinition();
        SyncRequest syncRequest = request.getSyncRequest();
        ReaderPerformanceLogger performance = ReaderPerformanceLogger.start(definition, syncRequest);
        SyncReadResult result = null;
        try {
            TableColumnMetadata columnMetadata = loadColumnMetadataWithProfile(definition, performance);
            List<String> columns = columnMetadata.getColumnNames();
            Map<String, Integer> columnJdbcTypes = columnMetadata.getColumnJdbcTypes();
            Map<String, Integer> columnSizes = columnMetadata.getColumnSizes();
            DatabaseType databaseType = resolveDatabaseTypeWithProfile(performance);
            performance.setFetchSize(applyReadFetchSize(databaseType));
            List<? extends TransferRecord> records = queryRecords(
                    definition.getRecordClass(), definition, syncRequest, columns, columnJdbcTypes,
                    columnSizes, databaseType, performance);
            List<Long> objectIds = collectObjectIdsWithProfile(records, definition, performance);
            result = SyncReadResult.success(records, objectIds);
            return result;
        } catch (TransferObjectFilterFieldException e) {
            result = SyncReadResult.failure(definition.getObjectType() + "同步过滤字段非法");
            return result;
        } catch (RuntimeException e) {
            result = SyncReadResult.failure(buildReadFailure(definition, e));
            return result;
        } finally {
            performance.finish(result);
        }
    }

    /** 读取表字段元数据并记录该阶段耗时，失败时同样保留已消耗时间。 */
    private TableColumnMetadata loadColumnMetadataWithProfile(TransferObjectDefinition<?> definition, ReaderPerformanceLogger performance) {
        long timer = performance.timer();
        TableColumnMetadata metadata = null;
        try {
            metadata = loadCachedColumnMetadata(definition.getTableName());
            return metadata;
        } finally {
            int columnCount = Objects.isNull(metadata) ? 0 : metadata.getColumnNames().size();
            performance.recordMetadata(performance.elapsed(timer), columnCount);
        }
    }

    /** 首次读取表元数据后在当前Reader生命周期内复用，加载失败不会进入缓存。 */
    private TableColumnMetadata loadCachedColumnMetadata(String tableName) {
        String cacheKey = normalizeIdentifier(tableName, "业务表名不能为空");
        return columnMetadataCache.computeIfAbsent(cacheKey,
                key -> loadColumnMetadata(dataSource, key));
    }

    /** 源库环境切换后立即清除所有由旧源库派生的读取缓存。 */
    @Override
    public void onDatabaseEnvironmentChanged(DatabaseEnvironmentChanged event) {
        if (!event.getChangedRoles().contains(DatabaseRole.SOURCE)) {
            return;
        }
        synchronized (columnMetadataCache) {
            columnMetadataCache.clear();
            if (databaseDerivedInBatchSize) {
                inBatchSize = null;
            }
        }
    }

    /** 解析源库类型并记录数据库识别耗时。 */
    private DatabaseType resolveDatabaseTypeWithProfile(ReaderPerformanceLogger performance) {
        long timer = performance.timer();
        DatabaseType databaseType = null;
        try {
            databaseType = resolveDatabaseType();
            return databaseType;
        } finally {
            performance.recordDatabaseResolve(performance.elapsed(timer), databaseType);
        }
    }

    /** 收集读取结果ID并记录该阶段耗时，失败时同样保留已消耗时间。 */
    private List<Long> collectObjectIdsWithProfile(List<? extends TransferRecord> records,
            TransferObjectDefinition<?> definition, ReaderPerformanceLogger performance) {
        long timer = performance.timer();
        try {
            return collectObjectIds(records, definition);
        } finally {
            performance.recordCollectIds(performance.elapsed(timer));
        }
    }

    /**
     * 构造带底层原因的读取失败信息。
     *
     * @param definition 同步定义
     * @param e 读取异常
     * @return 读取失败信息
     */
    private String buildReadFailure(TransferObjectDefinition<?> definition, RuntimeException e) {
        return definition.getObjectType() + "读取失败：" + e.getClass().getSimpleName() + resolveMessage(e);
    }

    /** 提取最深层异常消息，避免读取失败时只保留异常类型。 */
    private String resolveMessage(RuntimeException e) {
        Throwable current = e;
        String message = null;
        while (Objects.nonNull(current)) {
            if (StringUtils.hasText(current.getMessage())) {
                message = current.getMessage();
            }
            current = current.getCause();
        }
        if (!StringUtils.hasText(message)) {
            return "";
        }
        String normalized = message.replace('\r', ' ').replace('\n', ' ');
        if (normalized.length() > 200) {
            normalized = normalized.substring(0, 200);
        }
        return "，原因=" + normalized;
    }

    /**
     * 按同步定义查询对象数据。
     *
     * @param definition 同步对象定义
     * @param syncRequest 同步调用请求
     * @param <T> 同步实体类型
     * @return 对象数据集合
     */
    private <T extends TransferRecord> List<T> queryRecords(Class<T> recordClass, TransferObjectDefinition<?> definition,
            SyncRequest syncRequest, List<String> columns, Map<String, Integer> columnJdbcTypes,
            Map<String, Integer> columnSizes, DatabaseType databaseType,
            ReaderPerformanceLogger performance) {
        int queryBatchSize = resolveInBatchSize(databaseType);
        performance.setEffectiveInBatchSize(queryBatchSize);
        if (syncRequest.getValues().size() <= queryBatchSize) {
            return queryRecordsSingle(recordClass, definition, syncRequest, columns, columnJdbcTypes,
                    columnSizes, databaseType, performance);
        }
        List<T> records = new ArrayList<T>();
        List<Object> values = new ArrayList<>(syncRequest.getValues());
        for (int fromIndex = 0; fromIndex < values.size(); fromIndex += queryBatchSize) {
            int toIndex = Math.min(fromIndex + queryBatchSize, values.size());
            SyncRequest chunkRequest = SyncRequest.ofValues(
                    syncRequest.getBatchId(), syncRequest.getTaskId(), syncRequest.getFilterColumn(),
                    new LinkedHashSet<>(values.subList(fromIndex, toIndex)));
            records.addAll(queryRecordsSingle(recordClass, definition, chunkRequest, columns,
                    columnJdbcTypes, columnSizes, databaseType, performance));
        }
        return records;
    }

    /** 延迟解析并缓存源库类型对应的推荐IN查询批次大小。 */
    private int resolveInBatchSize(DatabaseType databaseType) {
        Integer resolved = inBatchSize;
        if (Objects.nonNull(resolved)) {
            return resolved.intValue();
        }
        synchronized (this) {
            if (Objects.isNull(inBatchSize)) {
                int recommended = Objects.isNull(databaseType)
                        ? DEFAULT_IN_BATCH_SIZE : databaseType.getRecommendedInBatchSize();
                inBatchSize = Integer.valueOf(
                        recommended > 0 ? recommended : DEFAULT_IN_BATCH_SIZE);
            }
            return inBatchSize.intValue();
        }
    }

    /** 按本次源库连接解析数据库类型，供数据库能力选择使用。 */
    private DatabaseType resolveDatabaseType() {
        return Objects.isNull(databaseResolver) ? null : databaseResolver.resolve(dataSource);
    }

    /** 按当前源库能力设置业务对象查询的JDBC Fetch Size。 */
    private int applyReadFetchSize(DatabaseType databaseType) {
        int fetchSize = Objects.isNull(databaseType) ? -1 : 500;
        namedParameterJdbcTemplate.getJdbcTemplate().setFetchSize(fetchSize);
        return fetchSize;
    }

    /** 执行一个不超过配置批次大小的 IN 查询。 */
    private <T extends TransferRecord> List<T> queryRecordsSingle(Class<T> recordClass,
            TransferObjectDefinition<?> definition, SyncRequest syncRequest, List<String> columns,
            Map<String, Integer> columnJdbcTypes, Map<String, Integer> columnSizes,
            DatabaseType databaseType, ReaderPerformanceLogger performance) {
        long planTimer = performance.timer();
        MapSqlParameterSource parameters;
        RowMapper<T> rowMapper;
        List<String> querySqls;
        try {
            parameters = buildParameters(
                    definition, syncRequest, columns, columnJdbcTypes);
            RowMapper<T> entityRowMapper = new EntityRowMapper<T>(recordClass);
            rowMapper = performance.isEnabled()
                    ? new ProfilingRowMapper<T>(entityRowMapper, performance) : entityRowMapper;
            querySqls = buildQuerySqls(definition, syncRequest, columns, columnJdbcTypes,
                    columnSizes, databaseType);
        } finally {
            performance.recordPlan(performance.elapsed(planTimer));
        }
        if (querySqls.size() == 1) {
            return executeQuery(querySqls.get(0), parameters, rowMapper, performance);
        }
        List<T> records = new ArrayList<T>(
                executeQuery(querySqls.get(0), parameters, rowMapper, performance));
        for (int queryIndex = 1; queryIndex < querySqls.size(); queryIndex++) {
            records.addAll(executeQuery(
                    querySqls.get(queryIndex), parameters, rowMapper, performance));
        }
        return records;
    }

    /** 构造单次读取需要执行的SQL；普通对象一条，需分流的CLOB对象两条。 */
    private List<String> buildQuerySqls(TransferObjectDefinition<?> definition, SyncRequest syncRequest,
            List<String> columns, Map<String, Integer> columnJdbcTypes,
            Map<String, Integer> columnSizes, DatabaseType databaseType) {
        List<String> inlineClobColumns = resolveInlineClobColumns(
                databaseType, columns, columnJdbcTypes);
        List<String> regularProjections = buildReadProjections(
                columns, columnJdbcTypes, columnSizes, databaseType, false);
        if (inlineClobColumns.isEmpty()) {
            return Collections.singletonList(
                    buildSql(definition, syncRequest, regularProjections, columns, null));
        }
        String smallClobPredicate = buildSmallClobPredicate(databaseType, inlineClobColumns);
        List<String> inlineClobProjections = buildReadProjections(
                columns, columnJdbcTypes, columnSizes, databaseType, true);
        List<String> querySqls = new ArrayList<String>(2);
        querySqls.add(buildSql(definition, syncRequest, inlineClobProjections, columns,
                smallClobPredicate));
        querySqls.add(buildSql(definition, syncRequest, regularProjections, columns,
                "not " + smallClobPredicate));
        return querySqls;
    }

    /** 执行单次 JDBC 查询并累计调用次数和完整查询耗时。 */
    private <T extends TransferRecord> List<T> executeQuery(String sql,
            MapSqlParameterSource parameters, RowMapper<T> rowMapper,
            ReaderPerformanceLogger performance) {
        long queryTimer = performance.timer();
        long queryCpuTimer = performance.cpuTimer();
        try {
            return namedParameterJdbcTemplate.query(sql, parameters, rowMapper);
        } finally {
            performance.recordQuery(
                    performance.elapsed(queryTimer), performance.cpuElapsed(queryCpuTimer));
        }
    }

    /** 解析当前数据库可以通过普通字符协议安全内联读取的 CLOB 列。 */
    private List<String> resolveInlineClobColumns(DatabaseType databaseType, List<String> columns,
            Map<String, Integer> columnJdbcTypes) {
        List<String> clobColumns = new ArrayList<String>();
        if (Objects.isNull(databaseType) || !databaseType.supportsInlineClobRead()) {
            return clobColumns;
        }
        for (String column : columns) {
            Integer jdbcType = resolveJdbcType(columnJdbcTypes, column);
            if (Objects.nonNull(jdbcType)
                    && (jdbcType.intValue() == Types.CLOB || jdbcType.intValue() == Types.NCLOB)) {
                clobColumns.add(column);
            }
        }
        return clobColumns;
    }

    /** 构造所有字符 LOB 均不超过内联阈值的条件。 */
    private String buildSmallClobPredicate(DatabaseType databaseType, List<String> clobColumns) {
        List<String> predicates = new ArrayList<String>();
        for (String column : clobColumns) {
            predicates.add("(" + column + " is null or "
                    + databaseType.buildInlineClobLengthExpression(column) + " <= "
                    + databaseType.getInlineClobCharacterLimit() + ")");
        }
        return "(" + StringUtils.collectionToDelimitedString(predicates, " and ") + ")";
    }

    /** 按数据库读取能力构造列投影，所有表达式均保持原始列别名。 */
    private List<String> buildReadProjections(List<String> columns,
            Map<String, Integer> columnJdbcTypes, Map<String, Integer> columnSizes,
            DatabaseType databaseType, boolean inlineClob) {
        List<String> projections = new ArrayList<String>();
        for (String column : columns) {
            Integer jdbcType = resolveJdbcType(columnJdbcTypes, column);
            if (inlineClob && Objects.nonNull(databaseType) && Objects.nonNull(jdbcType)
                    && (jdbcType.intValue() == Types.CLOB || jdbcType.intValue() == Types.NCLOB)) {
                projections.add(databaseType.buildInlineClobProjection(column));
                continue;
            }
            Integer columnSize = resolveColumnSize(columnSizes, column);
            if (Objects.nonNull(databaseType) && Objects.nonNull(jdbcType)
                    && Objects.nonNull(columnSize)
                    && databaseType.shouldProjectWideVarchar(
                            jdbcType.intValue(), columnSize.intValue())) {
                projections.add(databaseType.buildWideVarcharReadProjection(
                        column, columnSize.intValue()));
            } else {
                projections.add(column);
            }
        }
        return projections;
    }

    /**
     * 校验同步读取请求。
     *
     * @param request 同步读取请求
     * @return 失败原因，空表示校验通过
     */
    protected String validate(SyncReadRequest request) {
        if (Objects.isNull(request)) {
            return "同步读取请求不能为空";
        }
        if (Objects.isNull(request.getDefinition())) {
            return "同步读取定义不能为空";
        }
        if (Objects.isNull(request.getSyncRequest())) {
            return request.getDefinition().getObjectType() + "同步请求不能为空";
        }
        TransferObjectDefinition<?> definition = request.getDefinition();
        SyncRequest syncRequest = request.getSyncRequest();
        if (!StringUtils.hasText(definition.getObjectType())) {
            return "同步对象类型不能为空";
        }
        if (!StringUtils.hasText(definition.getTableName())) {
            return definition.getObjectType() + "同步表名不能为空";
        }
        if (Objects.isNull(definition.getRecordClass())) {
            return definition.getObjectType() + "同步实体类型不能为空";
        }
        if (!StringUtils.hasText(syncRequest.getFilterColumn())) {
            return definition.getObjectType() + "同步过滤字段不能为空";
        }
        if (CollectionUtils.isEmpty(syncRequest.getValues())) {
            return definition.getObjectType() + "同步过滤值不能为空";
        }
        return null;
    }

    /**
     * 构造读取 SQL。
     *
     * @param definition 同步对象定义
     * @param syncRequest 同步调用请求
     * @return 读取 SQL
     */
    protected String buildSql(TransferObjectDefinition<?> definition, SyncRequest syncRequest, List<String> columns) {
        return buildSql(definition, syncRequest, columns, columns, null);
    }

    /** 构造带读取投影和额外数据库能力过滤条件的读取 SQL。 */
    private String buildSql(TransferObjectDefinition<?> definition, SyncRequest syncRequest,
            List<String> projections, List<String> columns, String additionalFilterPart) {
        String filterColumn = resolveFilterColumn(syncRequest, columns);
        return sqlProvider.buildSelectSql(definition, projections, filterColumn,
                buildFilterParts(definition, columns), additionalFilterPart);
    }

    /**
     * 解析同步过滤字段列名。
     *
     * @param syncRequest 同步调用请求
     * @param columns 业务表列名集合
     * @return 过滤字段数据库列名
     */
    private String resolveFilterColumn(SyncRequest syncRequest, List<String> columns) {
        try {
            return requireColumn(columns, syncRequest.getFilterColumn());
        } catch (IllegalArgumentException e) {
            // 过滤字段非法是 spec 定义的独立失败语义，不能被统一包装成读取失败。
            throw new TransferObjectFilterFieldException(e);
        }
    }

    /**
     * 构造读取 SQL 参数。
     *
     * @param definition 同步对象定义
     * @param syncRequest 同步调用请求
     * @return 读取 SQL 参数
     */
    protected MapSqlParameterSource buildParameters(TransferObjectDefinition<?> definition, SyncRequest syncRequest,
            List<String> columns, Map<String, Integer> columnJdbcTypes) {
        MapSqlParameterSource parameters = new MapSqlParameterSource();
        String filterColumn = resolveFilterColumn(syncRequest, columns);
        Integer filterJdbcType = resolveJdbcType(columnJdbcTypes, filterColumn);
        if (Objects.nonNull(filterJdbcType)) {
            parameters.addValue(IDS_PARAM_NAME, syncRequest.getValues(), filterJdbcType);
        } else {
            parameters.addValue(IDS_PARAM_NAME, syncRequest.getValues());
        }
        for (int index = 0; index < definition.getFilters().size(); index++) {
            TransferObjectFilter filter = definition.getFilters().get(index);
            if (requiresValueParameter(filter)) {
                String columnName = resolveDefinitionFilterColumn(columns, filter.getKey());
                Integer jdbcType = resolveJdbcType(columnJdbcTypes, columnName);
                if (Objects.nonNull(jdbcType)) {
                    parameters.addValue(FILTER_PARAM_PREFIX + index, filter.getValue(), jdbcType);
                } else {
                    parameters.addValue(FILTER_PARAM_PREFIX + index, filter.getValue());
                }
            }
        }
        return parameters;
    }

    /**
     * 按真实列名解析 JDBC 类型。
     *
     * @param columnJdbcTypes 列类型映射
     * @param columnName 真实列名
     * @return JDBC 类型，无法解析时返回 null
     */
    private Integer resolveJdbcType(Map<String, Integer> columnJdbcTypes, String columnName) {
        if (Objects.isNull(columnJdbcTypes) || !StringUtils.hasText(columnName)) {
            return null;
        }
        return columnJdbcTypes.get(columnName.trim().toUpperCase());
    }

    /** 按真实列名解析字段声明长度。 */
    private Integer resolveColumnSize(Map<String, Integer> columnSizes, String columnName) {
        if (Objects.isNull(columnSizes) || !StringUtils.hasText(columnName)) {
            return null;
        }
        return columnSizes.get(columnName.trim().toUpperCase());
    }

    /**
     * 构造定义级过滤 SQL 片段。
     *
     * @param definition 同步对象定义
     * @return 过滤 SQL 片段
     */
    private List<String> buildFilterParts(TransferObjectDefinition<?> definition, List<String> columns) {
        List<String> parts = new ArrayList<String>();
        for (int index = 0; index < definition.getFilters().size(); index++) {
            String part = buildFilterPart(definition.getFilters().get(index), FILTER_PARAM_PREFIX + index, columns);
            if (StringUtils.hasText(part)) {
                parts.add(part);
            }
        }
        return parts;
    }

    /**
     * 构造单个过滤 SQL 片段。
     *
     * @param filter 过滤条件
     * @param paramName 参数名
     * @return 过滤 SQL 片段
     */
    private String buildFilterPart(TransferObjectFilter filter, String paramName, List<String> columns) {
        if (Objects.isNull(filter) || Objects.isNull(filter.getOperator())) {
            return null;
        }
        String columnName = resolveDefinitionFilterColumn(columns, filter.getKey());
        if (!StringUtils.hasText(columnName)) {
            return null;
        }
        if (TransferFilterOperator.EQUAL.equals(filter.getOperator())) {
            return columnName + " = :" + paramName;
        }
        if (TransferFilterOperator.NOT_EQUAL.equals(filter.getOperator())) {
            return columnName + " <> :" + paramName;
        }
        if (TransferFilterOperator.IS_NOT_NULL.equals(filter.getOperator())) {
            return columnName + " is not null";
        }
        throw new IllegalArgumentException("不支持的同步过滤操作符：" + filter.getOperator());
    }

    /**
     * 解析定义级过滤字段列名。
     *
     * @param columns 业务表列名集合
     * @param columnName 定义级过滤字段
     * @return 数据库真实列名
     */
    private String resolveDefinitionFilterColumn(List<String> columns, String columnName) {
        try {
            return requireColumn(columns, columnName);
        } catch (IllegalArgumentException e) {
            // 定义级过滤字段参与读取过滤条件，解析失败时保持与同步过滤字段一致的失败语义。
            throw new TransferObjectFilterFieldException(e);
        }
    }

    /**
     * 判断过滤条件是否需要参数值。
     *
     * @param filter 过滤条件
     * @return true 表示需要参数值
     */
    private boolean requiresValueParameter(TransferObjectFilter filter) {
        return Objects.nonNull(filter)
                && (TransferFilterOperator.EQUAL.equals(filter.getOperator())
                || TransferFilterOperator.NOT_EQUAL.equals(filter.getOperator()))
                && StringUtils.hasText(filter.getKey());
    }

    /**
     * 收集读取结果对象 ID。
     *
     * @param records 读取对象集合
     * @param definition 同步对象定义
     * @return 对象 ID 集合
     */
    private List<Long> collectObjectIds(List<? extends TransferRecord> records, TransferObjectDefinition<?> definition) {
        if (CollectionUtils.isEmpty(records)) {
            return new ArrayList<Long>();
        }
        return records.stream()
                .map(record -> resolveObjectId(record, definition))
                .collect(Collectors.toList());
    }

    /**
     * 解析单条记录的结果 ID。
     *
     * @param record 读取对象
     * @param definition 同步对象定义
     * @return 结果 ID
     */
    private Long resolveObjectId(TransferRecord record, TransferObjectDefinition<?> definition) {
        Long objectId = record.getId();
        if (Objects.nonNull(objectId)) {
            return objectId;
        }
        // ID 是同步控制账本对象标识，缺失或不可解析时必须让当前对象读取失败。
        throw new IllegalStateException(definition.getObjectType() + "结果ID无法解析");
    }

    /** Reader调用级性能汇总，仅在专用logger开启DEBUG时计时。 */
    private static final class ReaderPerformanceLogger {

        private static final Logger PROFILE_LOGGER = LoggerFactory.getLogger(
                DefaultSyncReader.class.getName() + ".readProfile");
        private static final ThreadMXBean THREAD_MX_BEAN = ManagementFactory.getThreadMXBean();
        private static final MemoryMXBean MEMORY_MX_BEAN = ManagementFactory.getMemoryMXBean();

        private final boolean enabled;
        private final long startNanos;
        private final long startThreadCpuNanos;
        private final long startGcCount;
        private final long startGcTimeMillis;
        private final long startHeapUsedBytes;
        private final String objectType;
        private final String tableName;
        private final int inputValueCount;

        private String databaseType = "UNKNOWN";
        private int projectionColumnCount;
        private int fetchSize = -1;
        private int effectiveInBatchSize;
        private int queryCount;
        private long metadataNanos;
        private long databaseResolveNanos;
        private long planNanos;
        private long jdbcQueryNanos;
        private long jdbcQueryCpuNanos;
        private long rowMaterializeNanos;
        private long rowMaterializeCpuNanos;
        private long collectIdsNanos;
        private int rowMaterializeCount;

        private ReaderPerformanceLogger(TransferObjectDefinition<?> definition, SyncRequest request) {
            this.enabled = PROFILE_LOGGER.isDebugEnabled();
            this.startNanos = enabled ? System.nanoTime() : 0L;
            this.startThreadCpuNanos = enabled ? currentThreadCpuNanos() : -1L;
            this.startGcCount = enabled ? currentGcCount() : -1L;
            this.startGcTimeMillis = enabled ? currentGcTimeMillis() : -1L;
            this.startHeapUsedBytes = enabled ? currentHeapUsedBytes() : -1L;
            this.objectType = definition.getObjectType();
            this.tableName = definition.getTableName();
            this.inputValueCount = CollectionUtils.isEmpty(request.getValues())
                    ? 0 : request.getValues().size();
        }

        private static ReaderPerformanceLogger start(TransferObjectDefinition<?> definition, SyncRequest request) {
            return new ReaderPerformanceLogger(definition, request);
        }

        private long timer() {
            return enabled ? System.nanoTime() : 0L;
        }

        private long elapsed(long timerNanos) {
            return enabled && timerNanos > 0L ? System.nanoTime() - timerNanos : 0L;
        }

        private long cpuTimer() {
            return enabled ? currentThreadCpuNanos() : -1L;
        }

        private long cpuElapsed(long timerNanos) {
            if (!enabled || timerNanos < 0L) {
                return 0L;
            }
            long current = currentThreadCpuNanos();
            return current >= timerNanos ? current - timerNanos : 0L;
        }

        private boolean isEnabled() {
            return enabled;
        }

        private void recordMetadata(long elapsedNanos, int columnCount) {
            if (!enabled) {
                return;
            }
            metadataNanos += elapsedNanos;
            projectionColumnCount = columnCount;
        }

        private void recordDatabaseResolve(long elapsedNanos, DatabaseType resolvedDatabaseType) {
            if (!enabled) {
                return;
            }
            databaseResolveNanos += elapsedNanos;
            databaseType = Objects.isNull(resolvedDatabaseType) ? "UNKNOWN" : resolvedDatabaseType.name();
        }

        private void recordPlan(long elapsedNanos) {
            if (enabled) {
                planNanos += elapsedNanos;
            }
        }

        private void recordQuery(long elapsedNanos, long cpuNanos) {
            if (!enabled) {
                return;
            }
            queryCount++;
            jdbcQueryNanos += elapsedNanos;
            jdbcQueryCpuNanos += cpuNanos;
        }

        private void recordRowMaterialize(long elapsedNanos, long cpuNanos) {
            if (!enabled) {
                return;
            }
            rowMaterializeCount++;
            rowMaterializeNanos += elapsedNanos;
            rowMaterializeCpuNanos += cpuNanos;
        }

        private void recordCollectIds(long elapsedNanos) {
            if (enabled) {
                collectIdsNanos += elapsedNanos;
            }
        }

        private void setEffectiveInBatchSize(int resolvedInBatchSize) {
            if (enabled) {
                effectiveInBatchSize = resolvedInBatchSize;
            }
        }

        private void setFetchSize(int resolvedFetchSize) {
            if (enabled) {
                fetchSize = resolvedFetchSize;
            }
        }

        private void finish(SyncReadResult result) {
            if (!enabled) {
                return;
            }
            boolean success = Objects.nonNull(result) && !result.hasFailure();
            int recordCount = Objects.isNull(result) ? 0 : result.getReadCount();
            long totalNanos = System.nanoTime() - startNanos;
            long queryOutsideMaterializeNanos = Math.max(0L, jdbcQueryNanos - rowMaterializeNanos);
            boolean threadCpuSupported = startThreadCpuNanos >= 0L;
            long totalThreadCpuNanos = threadCpuSupported
                    ? Math.max(0L, currentThreadCpuNanos() - startThreadCpuNanos) : -1L;
            long queryOutsideCpuNanos = threadCpuSupported
                    ? Math.max(0L, jdbcQueryCpuNanos - rowMaterializeCpuNanos) : -1L;
            long queryOutsideNonCpuNanos = threadCpuSupported
                    ? Math.max(0L, queryOutsideMaterializeNanos - queryOutsideCpuNanos) : -1L;
            long gcCountDelta = nonNegativeDelta(startGcCount, currentGcCount());
            long gcTimeMillisDelta = nonNegativeDelta(startGcTimeMillis, currentGcTimeMillis());
            long heapUsedAfterBytes = currentHeapUsedBytes();
            long heapUsedDeltaBytes = signedDelta(startHeapUsedBytes, heapUsedAfterBytes);
            PROFILE_LOGGER.debug("READ_PROFILE objectType={} table={} database={} success={} "
                            + "inputValues={} records={} projectionColumns={} fetchSize={} effectiveInBatchSize={} "
                            + "queries={} metadataUs={} databaseResolveUs={} planUs={} jdbcQueryUs={} "
                            + "jdbcQueryCpuUs={} rowMaterializeRows={} rowMaterializeUs={} "
                            + "rowMaterializeCpuUs={} queryOutsideMaterializeUs={} "
                            + "queryOutsideCpuUs={} queryOutsideNonCpuUs={} collectIdsUs={} totalUs={} "
                            + "totalThreadCpuUs={} gcCountDelta={} gcTimeMsDelta={} "
                            + "heapUsedBeforeBytes={} heapUsedAfterBytes={} heapUsedDeltaBytes={}",
                    objectType, tableName, databaseType, success,
                    inputValueCount, recordCount, projectionColumnCount, fetchSize, effectiveInBatchSize,
                    queryCount, micros(metadataNanos), micros(databaseResolveNanos), micros(planNanos),
                    micros(jdbcQueryNanos), micros(jdbcQueryCpuNanos), rowMaterializeCount,
                    micros(rowMaterializeNanos), micros(rowMaterializeCpuNanos),
                    micros(queryOutsideMaterializeNanos), micros(queryOutsideCpuNanos),
                    micros(queryOutsideNonCpuNanos), micros(collectIdsNanos), micros(totalNanos),
                    micros(totalThreadCpuNanos), gcCountDelta, gcTimeMillisDelta,
                    startHeapUsedBytes, heapUsedAfterBytes, heapUsedDeltaBytes);
        }

        private long micros(long nanos) {
            return nanos < 0L ? -1L : TimeUnit.NANOSECONDS.toMicros(nanos);
        }

        private static long currentThreadCpuNanos() {
            try {
                if (!THREAD_MX_BEAN.isCurrentThreadCpuTimeSupported()) {
                    return -1L;
                }
                if (!THREAD_MX_BEAN.isThreadCpuTimeEnabled()) {
                    THREAD_MX_BEAN.setThreadCpuTimeEnabled(true);
                }
                return THREAD_MX_BEAN.getCurrentThreadCpuTime();
            } catch (RuntimeException e) {
                return -1L;
            }
        }

        private static long currentGcCount() {
            long count = 0L;
            boolean available = false;
            for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                long value = bean.getCollectionCount();
                if (value >= 0L) {
                    count += value;
                    available = true;
                }
            }
            return available ? count : -1L;
        }

        private static long currentGcTimeMillis() {
            long timeMillis = 0L;
            boolean available = false;
            for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                long value = bean.getCollectionTime();
                if (value >= 0L) {
                    timeMillis += value;
                    available = true;
                }
            }
            return available ? timeMillis : -1L;
        }

        private static long currentHeapUsedBytes() {
            try {
                return MEMORY_MX_BEAN.getHeapMemoryUsage().getUsed();
            } catch (RuntimeException e) {
                return -1L;
            }
        }

        private static long nonNegativeDelta(long before, long after) {
            return before >= 0L && after >= before ? after - before : -1L;
        }

        private static long signedDelta(long before, long after) {
            return before >= 0L && after >= 0L ? after - before : 0L;
        }
    }

    /** 仅在Reader性能日志开启时累计单行物化耗时，不改变原RowMapper语义。 */
    private static final class ProfilingRowMapper<T extends TransferRecord> implements RowMapper<T> {

        private final RowMapper<T> delegate;
        private final ReaderPerformanceLogger performance;

        private ProfilingRowMapper(RowMapper<T> delegate, ReaderPerformanceLogger performance) {
            this.delegate = delegate;
            this.performance = performance;
        }

        @Override
        public T mapRow(java.sql.ResultSet resultSet, int rowNum) throws java.sql.SQLException {
            long materializeTimer = performance.timer();
            long materializeCpuTimer = performance.cpuTimer();
            try {
                return delegate.mapRow(resultSet, rowNum);
            } finally {
                performance.recordRowMaterialize(
                        performance.elapsed(materializeTimer),
                        performance.cpuElapsed(materializeCpuTimer));
            }
        }
    }


    /**
     * 读取器 SQL 生成器，仅生成业务表读取 SQL。
     *
     * @author by AI.Coding
     * @date 2026-06-10
     */
    private static class SyncSqlProvider {

        /**
         * 构建业务表读取 SQL。
         *
         * @param definition 同步定义
         * @param columns 业务表列名集合
         * @param filterColumn 读取范围过滤列
         * @param filterParts 定义级过滤片段
         * @return 业务表读取 SQL
         */
        String buildSelectSql(TransferObjectDefinition<?> definition, List<String> columns, String filterColumn,
                List<String> filterParts) {
            return buildSelectSql(definition, columns, filterColumn, filterParts, null);
        }

        /** 构建带数据库能力过滤条件的业务表读取 SQL。 */
        String buildSelectSql(TransferObjectDefinition<?> definition, List<String> columns, String filterColumn,
                List<String> filterParts, String additionalFilterPart) {
            StringBuilder sql = new StringBuilder("select ");
            sql.append(buildColumnList(columns, definition));
            sql.append(" from ").append(definition.getTableName());
            sql.append(" where ").append(filterColumn).append(" in (:").append(IDS_PARAM_NAME).append(")");
            if (!CollectionUtils.isEmpty(filterParts)) {
                sql.append(" and ").append(StringUtils.collectionToDelimitedString(filterParts, " and "));
            }
            if (StringUtils.hasText(additionalFilterPart)) {
                sql.append(" and ").append(additionalFilterPart);
            }
            return sql.toString();
        }

        /**
         * 构建查询列清单。
         *
         * @param columns 业务表列名集合
         * @param definition 同步定义
         * @return 查询列清单
         */
        private String buildColumnList(List<String> columns, TransferObjectDefinition<?> definition) {
            if (CollectionUtils.isEmpty(columns)) {
                throw new IllegalArgumentException("业务表读取列不能为空：" + definition.getTableName());
            }
            return StringUtils.collectionToDelimitedString(columns, ",");
        }
    }

    /**
     * 同步过滤字段异常，用于区分字段非法和普通读取异常。
     *
     * @author by AI.Coding
     * @date 2026-06-10
     */
    private static class TransferObjectFilterFieldException extends RuntimeException {

        /**
         * 创建同步过滤字段异常。
         *
         * @param cause 原始异常
         */
        TransferObjectFilterFieldException(Throwable cause) {
            super(cause);
        }
    }
}
