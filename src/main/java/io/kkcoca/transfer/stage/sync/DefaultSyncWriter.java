package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.database.connection.DatabaseRole;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.dialect.JdbcClobBindingMode;
import io.kkcoca.transfer.database.dialect.UnsupportedDatabaseException;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChanged;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangedListener;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.sync.insertifabsent.InsertIfAbsentDialect;
import io.kkcoca.transfer.stage.sync.insertifabsent.InsertIfAbsentDialects;
import io.kkcoca.transfer.stage.sync.insertifabsent.InsertIfAbsentWriteContext;
import io.kkcoca.transfer.util.ObjectIdOrdering;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 默认数据转储同步写入器，按实体映射将对象数据写入目标库。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class DefaultSyncWriter implements SyncWriter, SyncTableColumnSupport, DatabaseEnvironmentChangedListener {

    /** 日志记录器。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultSyncWriter.class);

    /** 默认 JDBC 写入内部分片大小，控制单次 executeBatch 的记录上限。 */
    public static final int DEFAULT_JDBC_BATCH_SIZE = 5000;

    /** 目标库命名参数 JDBC 模板，仅用于共享对象重复主键视为成功的兼容路径。 */
    private final NamedParameterJdbcTemplate namedParameterJdbcTemplate;
    /** 目标库数据源，用于读取业务表列名和执行位置参数批量写入。 */
    private final DataSource dataSource;
    /** JDBC 写入内部分片大小，避免单个对象一次 executeBatch 过大。 */
    private final int jdbcBatchSize;
    /** 可选数据库解析器；生产装配时用于加载目标数据库的 JDBC 写入能力。 */
    private final DatabaseResolver databaseResolver;
    /** 同步 SQL 生成器。 */
    private final SyncSqlProvider sqlProvider = new SyncSqlProvider();
    /** 目标表列元数据缓存，按 writer 实例隔离，统一提供列顺序和 JDBC 类型。 */
    private final ConcurrentMap<String, TableColumnMetadata> tableMetadataCache = new ConcurrentHashMap<>();
    /** 位置参数 INSERT SQL 缓存，按 writer 实例隔离。 */
    private final ConcurrentMap<String, String> positionalInsertSqlCache = new ConcurrentHashMap<>();

    /** 命名参数 INSERT SQL 缓存，供 duplicateKeyAsSuccess 兼容路径复用。 */
    private final ConcurrentMap<String, String> namedInsertSqlCache = new ConcurrentHashMap<>();
    /** 三类目标库缓存统一失效时使用的互斥对象。 */
    private final Object cacheInvalidationMonitor = new Object();
    /** 重复键视为成功的独立事务写入策略。 */
    private final DuplicateKeyAsSuccessSyncWriter duplicateKeyWriter;

    /**
     * 创建默认同步写入器。
     *
     * @param targetDataSource 目标库数据源
     */
    public DefaultSyncWriter(DataSource targetDataSource) {
        this(targetDataSource, DEFAULT_JDBC_BATCH_SIZE);
    }

    /**
     * 创建默认同步写入器。
     *
     * @param targetDataSource 目标库数据源
     * @param jdbcBatchSize JDBC 写入内部分片大小
     */
    public DefaultSyncWriter(DataSource targetDataSource, int jdbcBatchSize) {
        this(new NamedParameterJdbcTemplate(targetDataSource), targetDataSource, jdbcBatchSize, null);
    }

    /**
     * 创建带数据库类型解析的同步写入器。
     *
     * @param targetDataSource 目标库数据源
     * @param jdbcBatchSize JDBC 写入内部分片大小
     * @param databaseResolver 数据库类型解析器
     */
    public DefaultSyncWriter(DataSource targetDataSource, int jdbcBatchSize,
            DatabaseResolver databaseResolver) {
        this(new NamedParameterJdbcTemplate(targetDataSource), targetDataSource,
                jdbcBatchSize, databaseResolver);
    }
    /**
     * 创建默认同步写入器。
     *
     * @param namedParameterJdbcTemplate 目标库命名参数 JDBC 模板
     * @param dataSource 目标库数据源
     */
    public DefaultSyncWriter(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource) {
        this(namedParameterJdbcTemplate, dataSource, DEFAULT_JDBC_BATCH_SIZE, null);
    }

    /**
     * 创建默认同步写入器。
     *
     * @param namedParameterJdbcTemplate 目标库命名参数 JDBC 模板
     * @param dataSource 目标库数据源
     * @param jdbcBatchSize JDBC 写入内部分片大小
     */
    public DefaultSyncWriter(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource,
            int jdbcBatchSize) {
        this(namedParameterJdbcTemplate, dataSource, jdbcBatchSize, null);
    }

    /** 创建完整参数的同步写入器。 */
    public DefaultSyncWriter(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource,
            int jdbcBatchSize, DatabaseResolver databaseResolver) {
        this(namedParameterJdbcTemplate, dataSource, jdbcBatchSize, databaseResolver, null);
    }

    /** 创建生产使用的唯一 Writer 路由入口。 */
    public DefaultSyncWriter(DataSource dataSource, int jdbcBatchSize,
            DatabaseResolver databaseResolver, PlatformTransactionManager transactionManager) {
        this(new NamedParameterJdbcTemplate(dataSource), dataSource, jdbcBatchSize,
                databaseResolver, transactionManager);
    }

    /** 创建完整参数的同步写入器。 */
    private DefaultSyncWriter(NamedParameterJdbcTemplate namedParameterJdbcTemplate, DataSource dataSource,
            int jdbcBatchSize, DatabaseResolver databaseResolver,
            PlatformTransactionManager transactionManager) {
        this.namedParameterJdbcTemplate = namedParameterJdbcTemplate;
        this.dataSource = dataSource;
        this.jdbcBatchSize = resolveJdbcBatchSize(jdbcBatchSize);
        this.databaseResolver = databaseResolver;
        this.duplicateKeyWriter = new DuplicateKeyAsSuccessSyncWriter(transactionManager);
    }

    /**
     * 写入同步对象数据。
     *
     * @param request 同步写入请求
     * @return 同步写入结果
     */
    @Override
    public SyncWriteResult write(SyncWriteRequest request) {
        if (isDuplicateKeyAsSuccess(request)) {
            return duplicateKeyWriter.write(request);
        }
        return writeDirect(request);
    }

    /** 执行实际 JDBC 写入；路由策略不得再次进入公开入口。 */
    private SyncWriteResult writeDirect(SyncWriteRequest request) {
        String validationError = validate(request);
        if (StringUtils.hasText(validationError)) {
            return SyncWriteResult.failure(0, validationError);
        }
        TransferObjectDefinition<?> definition = request.getDefinition();
        int recordCount = CollectionUtils.isEmpty(request.getRecords()) ? 0 : request.getRecords().size();
        WriterPerformanceLogger performance = WriterPerformanceLogger.start(definition, recordCount);
        SyncWriteResult result = null;
        try {
            if (recordCount == 0) {
                result = SyncWriteResult.success(0);
                return result;
            }
            List<TransferRecord> orderedRecords = ObjectIdOrdering.sortedRecordsCopy(request.getRecords());
            TableColumnMetadata metadata = writableMetadata(
                    metadataFor(definition), orderedRecords);
            List<String> columns = metadata.getColumnNames();
            if (definition.isDuplicateKeyAsSuccess()) {
                DatabaseType databaseType = resolveTargetDatabaseType();
                InsertIfAbsentDialect dialect = InsertIfAbsentDialects.get(databaseType);
                performance.setMode("INSERT_IF_ABSENT");
                performance.setDatabaseType(databaseType);
                performance.setEffectiveBatchSize(dialect.resolveBatchSize(jdbcBatchSize));
                String namedInsertSql = namedInsertSqlFor(definition, columns);
                SqlParameterSource[] batchParameters = buildBatchParameters(orderedRecords, metadata.getColumnJdbcTypes());
                InsertIfAbsentWriteContext context = new InsertIfAbsentWriteContext(definition, namedInsertSql, columns, batchParameters, jdbcBatchSize,
                        (sql, parameters) -> executeNamedBatch(sql, parameters, performance));
                result = dialect.write(context);
                return result;
            }

            String insertSql = positionalInsertSqlFor(definition, columns);
            result = SyncWriteResult.success(executePreparedBatchInChunks(definition, insertSql, metadata, orderedRecords, performance));
            return result;
        } catch (RuntimeException e) {
            LOGGER.error("{}写入失败，table={}，recordCount={}", definition.getObjectType(), definition.getTableName(), request.getRecords().size(), e);
            result = SyncWriteResult.failure(0, definition.getObjectType() + "写入失败：" + e.getClass().getSimpleName());
            return result;
        } finally {
            performance.finish(result);
        }
    }

    /** 安全判断当前定义是否要求重复键按成功处理。 */
    private boolean isDuplicateKeyAsSuccess(SyncWriteRequest request) {
        return request != null && request.getDefinition() != null
                && request.getDefinition().isDuplicateKeyAsSuccess();
    }

    /**
     * 重复键视为成功的内部写入策略。
     *
     * <p>共享对象写入使用独立事务和对象类型互斥，实际 JDBC 与方言能力继续复用外层唯一实现。</p>
     */
    private final class DuplicateKeyAsSuccessSyncWriter {
        private final TransactionTemplate transactionTemplate;
        private final ConcurrentMap<String, ReentrantLock> objectTypeLocks =
                new ConcurrentHashMap<String, ReentrantLock>();

        private DuplicateKeyAsSuccessSyncWriter(PlatformTransactionManager transactionManager) {
            if (transactionManager == null) {
                this.transactionTemplate = null;
                return;
            }
            this.transactionTemplate = new TransactionTemplate(transactionManager);
            this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        }

        private SyncWriteResult write(final SyncWriteRequest request) {
            String objectType = objectType(request);
            if (!StringUtils.hasText(objectType)) {
                return writeInIndependentTransaction(request);
            }
            ReentrantLock lock = objectTypeLocks.computeIfAbsent(objectType, key -> new ReentrantLock());
            lock.lock();
            try {
                return writeInIndependentTransaction(request);
            } finally {
                lock.unlock();
            }
        }

        private SyncWriteResult writeInIndependentTransaction(final SyncWriteRequest request) {
            if (transactionTemplate == null) {
                return writeDirect(request);
            }
            return transactionTemplate.execute(status -> {
                SyncWriteResult result = writeDirect(request);
                if (result.hasFailure()) {
                    status.setRollbackOnly();
                }
                return result;
            });
        }

        private String objectType(SyncWriteRequest request) {
            return request == null || request.getDefinition() == null
                    ? null : request.getDefinition().getObjectType();
        }
    }

    /**
     * 获取目标表列元数据，避免 L3/L4 批次反复读取 JDBC metadata。
     *
     * @param definition 同步定义
     * @return 目标表列元数据
     */
    private TableColumnMetadata metadataFor(final TransferObjectDefinition<?> definition) {
        return tableMetadataCache.computeIfAbsent(definition.getTableName(),
                tableName -> loadColumnMetadata(dataSource, tableName));
    }

    /**
     * 仅保留来源实体和目标表共有的写入列。
     *
     * <p>异构目标库允许存在来源库没有的额外可空字段或默认值字段；这类字段必须从 INSERT
     * 列表省略，由目标库写入 null 或应用默认值。若同批记录的列集合不一致，则仍视为读取结果异常。</p>
     */
    private TableColumnMetadata writableMetadata(TableColumnMetadata targetMetadata,
            List<? extends TransferRecord> records) {
        List<String> writableColumns = new ArrayList<String>();
        Map<String, Integer> writableTypes = new LinkedHashMap<String, Integer>();
        Map<String, Integer> writableSizes = new LinkedHashMap<String, Integer>();
        for (String column : targetMetadata.getColumnNames()) {
            boolean present = records.get(0).contains(column);
            for (int index = 1; index < records.size(); index++) {
                if (records.get(index).contains(column) != present) {
                    throw new IllegalArgumentException("同批虚拟实体写入列不一致：" + column);
                }
            }
            if (!present) {
                continue;
            }
            String normalizedColumn = column.trim().toUpperCase(Locale.ENGLISH);
            Integer jdbcType = targetMetadata.getColumnJdbcTypes().get(normalizedColumn);
            if (Objects.isNull(jdbcType)) {
                throw new IllegalArgumentException("目标表缺少列JDBC类型：" + column);
            }
            writableColumns.add(column);
            writableTypes.put(normalizedColumn, jdbcType);
            Integer columnSize = targetMetadata.getColumnSizes().get(normalizedColumn);
            if (Objects.nonNull(columnSize)) {
                writableSizes.put(normalizedColumn, columnSize);
            }
        }
        if (writableColumns.isEmpty()) {
            throw new IllegalArgumentException("来源实体与目标表不存在共有写入列");
        }
        return new TableColumnMetadata(writableColumns, writableTypes, writableSizes);
    }

    /** 目标库环境切换后立即清除所有由旧目标库派生的写入缓存。 */
    @Override
    public void onDatabaseEnvironmentChanged(DatabaseEnvironmentChanged event) {
        if (!event.getChangedRoles().contains(DatabaseRole.TARGET)) {
            return;
        }
        synchronized (cacheInvalidationMonitor) {
            tableMetadataCache.clear();
            positionalInsertSqlCache.clear();
            namedInsertSqlCache.clear();
        }
    }

    /**
     * 获取位置参数 INSERT SQL。
     *
     * @param definition 同步定义
     * @param columns 表列清单
     * @return 位置参数 INSERT SQL
     */
    private String positionalInsertSqlFor(final TransferObjectDefinition<?> definition, final List<String> columns) {
        String cacheKey = insertSqlCacheKey(definition, columns);
        return positionalInsertSqlCache.computeIfAbsent(cacheKey,
                tableName -> sqlProvider.buildPositionalInsertSql(definition, columns));
    }

    /**
     * 获取命名参数 INSERT SQL。
     *
     * @param definition 同步定义
     * @param columns 表列清单
     * @return 命名参数 INSERT SQL
     */
    private String namedInsertSqlFor(final TransferObjectDefinition<?> definition, final List<String> columns) {
        String cacheKey = insertSqlCacheKey(definition, columns);
        return namedInsertSqlCache.computeIfAbsent(cacheKey,
                tableName -> sqlProvider.buildNamedInsertSql(definition, columns));
    }

    /** 按表名和本次有效列集合生成 INSERT SQL 缓存键。 */
    private String insertSqlCacheKey(TransferObjectDefinition<?> definition, List<String> columns) {
        return definition.getTableName() + '|' + String.join(",", columns);
    }

    /**
     * 按配置分片执行 PreparedStatement 批量写入。
     *
     * @param insertSql 位置参数 INSERT SQL
     * @param metadata 目标表列元数据
     * @param records 待写入记录
     * @return 写入成功数量
     */
    private int executePreparedBatchInChunks(TransferObjectDefinition<?> definition, String insertSql,
            TableColumnMetadata metadata, List<? extends TransferRecord> records,
            WriterPerformanceLogger performance) {
        Connection connection = Objects.isNull(databaseResolver) ? null : DataSourceUtils.getConnection(dataSource);
        try {
            DatabaseType databaseType = resolveDatabaseType(connection);
            performance.setDatabaseType(databaseType);
            int effectiveBatchSize = resolveEffectiveJdbcBatchSize(databaseType, metadata);
            performance.setEffectiveBatchSize(effectiveBatchSize);
            Set<Integer> smallClobColumns = resolveSmallClobColumns(
                    metadata, records, databaseType);
            if (!smallClobColumns.isEmpty()) {
                performance.setMode("SMALL_CLOB_STRING");
            }
            String effectiveInsertSql = buildSmallClobInsertSql(
                    definition, metadata, databaseType, smallClobColumns, insertSql);
            int writeCount = 0;
            for (int fromIndex = 0; fromIndex < records.size(); fromIndex += effectiveBatchSize) {
                int toIndex = Math.min(fromIndex + effectiveBatchSize, records.size());
                List<? extends TransferRecord> chunkRecords = records.subList(fromIndex, toIndex);
                long timer = performance.timer();
                int[] updateCounts = smallClobColumns.isEmpty()
                        ? executePreparedBatch(connection, effectiveInsertSql, metadata,
                                chunkRecords, databaseType)
                        : executePreparedBatch(connection, effectiveInsertSql, metadata,
                                chunkRecords, databaseType, smallClobColumns);
                performance.recordBatch(performance.elapsed(timer));
                writeCount += sumUpdateCounts(updateCounts, chunkRecords.size());
            }
            return writeCount;
        } finally {
            if (Objects.nonNull(connection)) {
                DataSourceUtils.releaseConnection(connection, dataSource);
            }
        }
    }

    /**
     * 使用 PreparedStatement 位置参数执行批量写入。
     *
     * @param connection 当前写入连接
     * @param insertSql 位置参数 INSERT SQL
     * @param metadata 目标表列元数据
     * @param records 待写入记录
     * @param databaseType 当前目标数据库类型，无法识别时为 null
     * @return JDBC batch 返回值
     */
    protected int[] executePreparedBatch(Connection connection, String insertSql,
            TableColumnMetadata metadata,
            List<? extends TransferRecord> records,
            DatabaseType databaseType) {
        return executePreparedBatch(connection, insertSql, metadata, records,
                databaseType, Collections.<Integer>emptySet());
    }

    /** 使用指定的小 CLOB 字符串列执行批量写入。 */
    private int[] executePreparedBatch(Connection connection, String insertSql,
            TableColumnMetadata metadata, List<? extends TransferRecord> records,
            DatabaseType databaseType, Set<Integer> smallClobColumns) {
        Connection writeConnection = connection;
        boolean releaseConnection = Objects.isNull(writeConnection);
        if (releaseConnection) {
            writeConnection = DataSourceUtils.getConnection(dataSource);
        }
        PreparedStatement statement = null;
        try {
            statement = writeConnection.prepareStatement(insertSql);
            for (TransferRecord record : records) {
                bindRecord(statement, metadata, record, databaseType, smallClobColumns);
                statement.addBatch();
            }
            return statement.executeBatch();
        } catch (SQLException e) {
            logSqlExceptionChain(e);
            throw new IllegalStateException("批量写入执行失败", e);
        } finally {
            closeStatement(statement);
            if (releaseConnection) {
                DataSourceUtils.releaseConnection(writeConnection, dataSource);
            }
        }
    }

    /**
     * 解析 JDBC 写入内部分片大小，非法配置回退到默认值。
     *
     * @param jdbcBatchSize 配置值
     * @return 有效分片大小
     */
    private int resolveJdbcBatchSize(int jdbcBatchSize) {
        return jdbcBatchSize < 1 ? DEFAULT_JDBC_BATCH_SIZE : jdbcBatchSize;
    }

    /** 根据当前数据库能力和目标表字段类型解析 JDBC 分片大小。 */
    private int resolveEffectiveJdbcBatchSize(DatabaseType databaseType,
            TableColumnMetadata metadata) {
        return Objects.isNull(databaseType) ? jdbcBatchSize
                : Math.min(jdbcBatchSize, databaseType.getMaxWriterJdbcBatchSize(
                        containsLobColumn(metadata)));
    }

    /** 判断目标表是否包含需要专用 JDBC 绑定的 LOB 字段。 */
    private boolean containsLobColumn(TableColumnMetadata metadata) {
        for (Integer jdbcType : metadata.getColumnJdbcTypes().values()) {
            if (Objects.nonNull(jdbcType) && isLobJdbcType(jdbcType.intValue())) {
                return true;
            }
        }
        return false;
    }

    /** 判断 JDBC 类型是否为字符或二进制大对象。 */
    private boolean isLobJdbcType(int jdbcType) {
        return jdbcType == Types.CLOB || jdbcType == Types.NCLOB || jdbcType == Types.BLOB;
    }

    /** 解析本次 Writer 调用中可安全使用普通字符串协议的 CLOB 列。 */
    private Set<Integer> resolveSmallClobColumns(TableColumnMetadata metadata,
            List<? extends TransferRecord> records, DatabaseType databaseType) {
        if (Objects.isNull(databaseType) || !databaseType.supportsSmallClobStringWrite()) {
            return Collections.emptySet();
        }
        Set<Integer> result = new HashSet<Integer>();
        List<String> columns = metadata.getColumnNames();
        Map<String, Integer> columnJdbcTypes = metadata.getColumnJdbcTypes();
        int characterLimit = databaseType.getSmallClobWriteCharacterLimit();
        for (int index = 0; index < columns.size(); index++) {
            String column = columns.get(index);
            Integer jdbcType = columnJdbcTypes.get(column.trim().toUpperCase());
            if (Objects.nonNull(jdbcType) && jdbcType.intValue() == Types.CLOB
                    && isSmallClobColumn(column, records, characterLimit)) {
                result.add(Integer.valueOf(index));
            }
        }
        return result;
    }

    /** 判断一列的全部非空值是否都是阈值内字符串。 */
    private boolean isSmallClobColumn(String column, List<? extends TransferRecord> records,
            int characterLimit) {
        boolean hasValue = false;
        for (TransferRecord record : records) {
            if (!record.contains(column)) {
                throw new IllegalArgumentException("虚拟实体缺少写入列：" + column);
            }
            Object value = record.get(column);
            if (Objects.isNull(value)) {
                continue;
            }
            if (!(value instanceof String) || ((String) value).length() > characterLimit) {
                return false;
            }
            hasValue = true;
        }
        return hasValue;
    }

    /** 为小 CLOB 列构建普通字符串参数 SQL；无小 CLOB 时沿用缓存 SQL。 */
    private String buildSmallClobInsertSql(TransferObjectDefinition<?> definition,
            TableColumnMetadata metadata, DatabaseType databaseType,
            Set<Integer> smallClobColumns, String insertSql) {
        if (smallClobColumns.isEmpty()) {
            return insertSql;
        }
        List<String> parameterExpressions = new ArrayList<String>();
        for (int index = 0; index < metadata.getColumnNames().size(); index++) {
            parameterExpressions.add(smallClobColumns.contains(Integer.valueOf(index))
                    ? databaseType.buildSmallClobWriteParameterExpression() : "?");
        }
        return sqlProvider.buildPositionalInsertSql(
                definition, metadata.getColumnNames(), parameterExpressions);
    }

    /** 根据本次写入的实际连接解析数据库类型，不跨写入缓存。 */
    private DatabaseType resolveDatabaseType(Connection connection) {
        if (Objects.isNull(databaseResolver)) {
            return null;
        }
        try {
            return databaseResolver.resolve(connection);
        } catch (UnsupportedDatabaseException e) {
            LOGGER.warn("目标数据库类型无法识别，保留标准 JDBC 写入能力", e);
            return null;
        }
    }

    /** 使用当前事务连接解析目标数据库类型。 */
    private DatabaseType resolveTargetDatabaseType() {
        if (Objects.isNull(databaseResolver)) {
            return null;
        }
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            return resolveDatabaseType(connection);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    /**
     * 将单条虚拟实体按列顺序绑定到 PreparedStatement。
     *
     * @param statement PreparedStatement
     * @param metadata 目标表列元数据
     * @param record 虚拟实体
     * @param databaseType 当前目标数据库类型，无法识别时为 null
     * @throws SQLException JDBC 参数绑定失败时抛出
     */
    private void bindRecord(PreparedStatement statement, TableColumnMetadata metadata,
            TransferRecord record, DatabaseType databaseType,
            Set<Integer> smallClobColumns) throws SQLException {
        List<String> columns = metadata.getColumnNames();
        Map<String, Integer> columnJdbcTypes = metadata.getColumnJdbcTypes();
        int parameterIndex = 1;
        for (int index = 0; index < columns.size(); index++) {
            String column = columns.get(index);
            if (!record.contains(column)) {
                throw new IllegalArgumentException("虚拟实体缺少写入列：" + column);
            }
            Integer jdbcType = columnJdbcTypes.get(column.trim().toUpperCase());
            if (Objects.isNull(jdbcType)) {
                throw new IllegalArgumentException("目标表缺少列JDBC类型：" + column);
            }
            Object value = record.get(column);
            if (smallClobColumns.contains(Integer.valueOf(index))) {
                if (Objects.isNull(value)) {
                    statement.setNull(parameterIndex, Types.VARCHAR);
                } else {
                    statement.setString(parameterIndex, (String) value);
                }
            } else if (Objects.isNull(value)) {
                statement.setNull(parameterIndex, jdbcType.intValue());
            } else {
                bindValue(statement, parameterIndex, value, jdbcType.intValue(), databaseType);
            }
            parameterIndex++;
        }
    }

    /** 根据当前数据库能力绑定字段值。 */
    private void bindValue(PreparedStatement statement, int index, Object value, int jdbcType,
            DatabaseType databaseType) throws SQLException {
        if (jdbcType == Types.CLOB && value instanceof String) {
            if (Objects.nonNull(databaseType)
                    && databaseType.getClobBindingMode() == JdbcClobBindingMode.TYPED_OBJECT) {
                statement.setObject(index, value, Types.CLOB);
                return;
            }
            String text = (String) value;
            statement.setCharacterStream(index, new StringReader(text), text.length());
            return;
        }
        if (jdbcType == Types.NCLOB && value instanceof String) {
            String text = (String) value;
            statement.setNCharacterStream(index, new StringReader(text), text.length());
            return;
        }
        if (jdbcType == Types.BLOB && value instanceof byte[]) {
            byte[] bytes = (byte[]) value;
            statement.setBinaryStream(index, new ByteArrayInputStream(bytes), bytes.length);
            return;
        }
        // 普通非空字段保留驱动原有推断行为，避免 Oracle 适配改变其他数据库的类型转换语义。
        statement.setObject(index, value);
    }

    /**
     * 输出 SQLException 的 nextException 链，BatchUpdateException 的真实数据库错误通常位于该链中。
     */
    private void logSqlExceptionChain(SQLException exception) {
        SQLException current = exception;
        int index = 0;
        while (Objects.nonNull(current)) {
            LOGGER.error("JDBC写入异常链[{}]，sqlState={}，errorCode={}，message={}",
                    index++, current.getSQLState(), current.getErrorCode(), current.getMessage());
            SQLException next = current.getNextException();
            if (Objects.equals(current, next)) {
                return;
            }
            current = next;
        }
    }

    /**
     * 关闭 PreparedStatement，关闭失败转为运行时异常，确保调用方能回滚外层事务。
     *
     * @param statement PreparedStatement
     */
    private void closeStatement(PreparedStatement statement) {
        if (Objects.isNull(statement)) {
            return;
        }
        try {
            statement.close();
        } catch (SQLException e) {
            throw new IllegalStateException("关闭批量写入Statement失败", e);
        }
    }

    /** 执行命名参数 JDBC Batch 并记录实际调用耗时。 */
    private int[] executeNamedBatch(String sql, SqlParameterSource[] parameters,
            WriterPerformanceLogger performance) {
        long timer = performance.timer();
        try {
            return namedParameterJdbcTemplate.batchUpdate(sql, parameters);
        } finally {
            performance.recordBatch(performance.elapsed(timer));
        }
    }

    /**
     * 汇总 JDBC batch 写入数量。
     * <p>
     * 部分驱动在批量重写或批量协议下无法返回逐行影响数，会返回 {@link Statement#SUCCESS_NO_INFO}。
     * 该场景表示对应批次项执行成功但影响行未知，转储写入按请求记录数计入成功，避免 MySQL
     * rewriteBatchedStatements=true 时 writeCount 被累加为负数。
     *
     * @param updateCounts JDBC batch 返回值
     * @param attemptedCount 本次尝试写入的记录数
     * @return 写入成功数量
     */
    private int sumUpdateCounts(int[] updateCounts, int attemptedCount) {
        if (Objects.isNull(updateCounts) || updateCounts.length == 0) {
            return 0;
        }
        if (updateCounts.length == 1 && updateCounts[0] == Statement.SUCCESS_NO_INFO) {
            return attemptedCount;
        }
        int writeCount = 0;
        for (int updateCount : updateCounts) {
            if (updateCount == Statement.SUCCESS_NO_INFO) {
                writeCount++;
            } else if (updateCount == Statement.EXECUTE_FAILED) {
                throw new IllegalStateException("批量写入存在失败项");
            } else {
                writeCount += updateCount;
            }
        }
        return writeCount;
    }

    /**
     * 校验同步写入请求。
     *
     * @param records 有序写入记录
     * @return 失败原因，空表示校验通过
     */
    private String validate(SyncWriteRequest request) {
        if (Objects.isNull(request)) {
            return "同步写入请求不能为空";
        }
        if (Objects.isNull(request.getDefinition())) {
            return "同步写入定义不能为空";
        }
        TransferObjectDefinition<?> definition = request.getDefinition();
        if (!StringUtils.hasText(definition.getObjectType())) {
            return "同步对象类型不能为空";
        }
        if (Objects.isNull(definition.getRecordClass())) {
            return definition.getObjectType() + "同步实体类型不能为空";
        }
        if (!StringUtils.hasText(definition.getTableName())) {
            return definition.getObjectType() + "同步表名不能为空";
        }
        return null;
    }

    /**
     * 构建批量写入参数。
     *
     * @param request 同步写入请求
     * @param columnJdbcTypes 目标表列 JDBC 类型
     * @return 批量写入参数
     */
    private SqlParameterSource[] buildBatchParameters(List<? extends TransferRecord> records,
            Map<String, Integer> columnJdbcTypes) {
        SqlParameterSource[] parameters = new SqlParameterSource[records.size()];
        for (int index = 0; index < records.size(); index++) {
            TransferRecord record = records.get(index);
            parameters[index] = new EntitySqlParameterSource(record, columnJdbcTypes);
        }
        return parameters;
    }

    /** Writer批次级性能汇总，仅在专用logger开启DEBUG时计时。 */
    private static final class WriterPerformanceLogger {

        private static final Logger PROFILE_LOGGER = LoggerFactory.getLogger(
                DefaultSyncWriter.class.getName() + ".writeProfile");

        private final boolean enabled;
        private final long startNanos;
        private final String objectType;
        private final String tableName;
        private final int recordCount;

        private String mode = "PREPARED_BATCH";
        private String databaseType = "UNKNOWN";
        private int effectiveBatchSize;
        private int batchCount;
        private long jdbcBatchNanos;

        private WriterPerformanceLogger(TransferObjectDefinition<?> definition, int recordCount) {
            this.enabled = PROFILE_LOGGER.isDebugEnabled();
            this.startNanos = enabled ? System.nanoTime() : 0L;
            this.objectType = definition.getObjectType();
            this.tableName = definition.getTableName();
            this.recordCount = recordCount;
        }

        private static WriterPerformanceLogger start(TransferObjectDefinition<?> definition, int recordCount) {
            return new WriterPerformanceLogger(definition, recordCount);
        }

        private long timer() {
            return enabled ? System.nanoTime() : 0L;
        }

        private long elapsed(long timerNanos) {
            return enabled && timerNanos > 0L ? System.nanoTime() - timerNanos : 0L;
        }

        private void recordBatch(long elapsedNanos) {
            if (!enabled) {
                return;
            }
            batchCount++;
            jdbcBatchNanos += elapsedNanos;
        }

        private void setMode(String mode) {
            this.mode = mode;
        }

        private void setDatabaseType(DatabaseType databaseType) {
            this.databaseType = Objects.isNull(databaseType) ? "UNKNOWN" : databaseType.name();
        }

        private void setEffectiveBatchSize(int effectiveBatchSize) {
            this.effectiveBatchSize = effectiveBatchSize;
        }

        private void finish(SyncWriteResult result) {
            if (!enabled) {
                return;
            }
            boolean success = Objects.nonNull(result) && !result.hasFailure();
            int writeCount = Objects.isNull(result) ? 0 : result.getWriteCount();
            long totalNanos = System.nanoTime() - startNanos;
            PROFILE_LOGGER.debug("WRITE_PROFILE objectType={} table={} mode={} database={} success={} "
                            + "records={} writes={} effectiveBatchSize={} batches={} "
                            + "jdbcBatchUs={} totalUs={}",
                    objectType, tableName, mode, databaseType, success, recordCount, writeCount,
                    effectiveBatchSize, batchCount, micros(jdbcBatchNanos), micros(totalNanos));
        }

        private long micros(long nanos) {
            return TimeUnit.NANOSECONDS.toMicros(nanos);
        }
    }

    /**
     * 同步 SQL 生成器，基于同步定义和列名集合生成业务表写入 SQL。
     *
     * @author by AI.Coding
     * @date 2026-06-10
     */
    static class SyncSqlProvider {

        /**
         * 构建业务表命名参数插入 SQL。
         *
         * @param definition 同步定义
         * @param columns 业务表列名集合
         * @return 业务表插入 SQL
         */
        String buildNamedInsertSql(TransferObjectDefinition<?> definition, List<String> columns) {
            validateColumns(definition, columns);
            List<String> params = new ArrayList<String>();
            for (String column : columns) {
                params.add(":" + column);
            }
            return buildInsertSql(definition.getTableName(), columns, params);
        }

        /**
         * 构建业务表位置参数插入 SQL。
         *
         * @param definition 同步定义
         * @param columns 业务表列名集合
         * @return 业务表插入 SQL
         */
        String buildPositionalInsertSql(TransferObjectDefinition<?> definition, List<String> columns) {
            validateColumns(definition, columns);
            List<String> params = new ArrayList<String>();
            for (int index = 0; index < columns.size(); index++) {
                params.add("?");
            }
            return buildInsertSql(definition.getTableName(), columns, params);
        }

        /** 使用调用方给定的参数表达式构建位置参数 INSERT SQL。 */
        String buildPositionalInsertSql(TransferObjectDefinition<?> definition, List<String> columns,
                List<String> parameterExpressions) {
            validateColumns(definition, columns);
            if (parameterExpressions.size() != columns.size()) {
                throw new IllegalArgumentException("写入参数表达式数量与列数量不一致："
                        + definition.getTableName());
            }
            return buildInsertSql(definition.getTableName(), columns, parameterExpressions);
        }

        /**
         * 构建 INSERT SQL 文本。
         *
         * @param tableName 表名
         * @param columns 列名集合
         * @param params 参数占位符集合
         * @return INSERT SQL
         */
        private String buildInsertSql(String tableName, List<String> columns, List<String> params) {
            return "insert into " + tableName + "(" + StringUtils.collectionToDelimitedString(columns, ",")
                    + ")values(" + StringUtils.collectionToDelimitedString(params, ",") + ")";
        }

        /**
         * 校验业务表写入列。
         *
         * @param definition 同步定义
         * @param columns 业务表列名集合
         */
        private void validateColumns(TransferObjectDefinition<?> definition, List<String> columns) {
            if (CollectionUtils.isEmpty(columns)) {
                throw new IllegalArgumentException("业务表写入列不能为空：" + definition.getTableName());
            }
        }
    }

    /**
     * 虚拟实体 SQL 参数源，按数据库列名向 JDBC 暴露命名参数。
     *
     * @author by AI.Coding
     * @date 2026-06-10
     */
    public static class EntitySqlParameterSource implements SqlParameterSource {

        /** 虚拟实体。 */
        private final TransferRecord entity;
        /** 目标表列 JDBC 类型。 */
        private final Map<String, Integer> columnJdbcTypes;

        /**
         * 创建虚拟实体 SQL 参数源。
         *
         * @param entity 虚拟实体
         */
        public EntitySqlParameterSource(TransferRecord entity) {
            this(entity, java.util.Collections.<String, Integer>emptyMap());
        }

        /**
         * 创建带目标列类型的虚拟实体 SQL 参数源。
         *
         * @param entity 虚拟实体
         * @param columnJdbcTypes 目标表列 JDBC 类型
         */
        public EntitySqlParameterSource(TransferRecord entity, Map<String, Integer> columnJdbcTypes) {
            this.entity = entity;
            this.columnJdbcTypes = Objects.isNull(columnJdbcTypes)
                    ? java.util.Collections.<String, Integer>emptyMap() : columnJdbcTypes;
        }

        /**
         * 判断参数是否存在。
         *
         * @param paramName 参数名
         * @return true 表示虚拟实体包含该列
         */
        @Override
        public boolean hasValue(String paramName) {
            return entity.contains(paramName);
        }

        /**
         * 获取参数值。
         *
         * @param paramName 参数名
         * @return 参数值
         */
        @Override
        public Object getValue(String paramName) {
            if (!hasValue(paramName)) {
                throw new IllegalArgumentException("虚拟实体缺少写入列：" + paramName);
            }
            return entity.get(paramName);
        }

        /**
         * 获取 SQL 类型。
         *
         * @param paramName 参数名
         * @return 目标列 JDBC 类型，未提供元数据时返回 TYPE_UNKNOWN
         */
        @Override
        public int getSqlType(String paramName) {
            if (!StringUtils.hasText(paramName)) {
                return TYPE_UNKNOWN;
            }
            Integer jdbcType = columnJdbcTypes.get(paramName.trim().toUpperCase());
            if (Objects.isNull(jdbcType)) {
                return TYPE_UNKNOWN;
            }
            Object value = entity.contains(paramName) ? entity.get(paramName) : null;
            if (Objects.isNull(value) || isLobType(jdbcType.intValue())) {
                return jdbcType.intValue();
            }
            return TYPE_UNKNOWN;
        }

        private boolean isLobType(int jdbcType) {
            return jdbcType == Types.CLOB || jdbcType == Types.NCLOB || jdbcType == Types.BLOB;
        }

        /**
         * 获取类型名称。
         *
         * @param paramName 参数名
         * @return 类型名称
         */
        @Override
        public String getTypeName(String paramName) {
            return null;
        }
    }

    /** JDBC LOB 值物化器，阻止依赖源连接的 Locator 跨连接传播。 */
    private static final class JdbcLobMaterializer {

        private static final int BUFFER_SIZE = 8192;

        private JdbcLobMaterializer() {
        }

        static Object materialize(Object value) throws SQLException {
            if (value instanceof Clob) {
                return readClob((Clob) value);
            }
            if (value instanceof Blob) {
                return readBlob((Blob) value);
            }
            return value;
        }

        private static String readClob(Clob clob) throws SQLException {
            StringBuilder content = new StringBuilder();
            try (Reader reader = clob.getCharacterStream()) {
                char[] buffer = new char[BUFFER_SIZE];
                int read;
                while ((read = reader.read(buffer)) != -1) {
                    if (read > 0) {
                        content.append(buffer, 0, read);
                    }
                }
                return content.toString();
            } catch (IOException e) {
                throw new SQLException("读取CLOB失败", e);
            }
        }

        private static byte[] readBlob(Blob blob) throws SQLException {
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            try (InputStream input = blob.getBinaryStream()) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    if (read > 0) {
                        content.write(buffer, 0, read);
                    }
                }
                return content.toByteArray();
            } catch (IOException e) {
                throw new SQLException("读取BLOB失败", e);
            }
        }
    }

    /**
     * 虚拟实体行映射器，将结果集列按数据库列名写入实体。
     *
     * @param <T> 虚拟实体类型
     * @author by AI.Coding
     * @date 2026-06-10
     */
    public static class EntityRowMapper<T extends TransferRecord> implements RowMapper<T> {

        /** 虚拟实体类型。 */
        private final Class<T> recordClass;

        /**
         * 创建虚拟实体行映射器。
         *
         * @param recordClass 虚拟实体类型
         */
        public EntityRowMapper(Class<T> recordClass) {
            this.recordClass = recordClass;
        }

        /**
         * 将当前结果集行映射为虚拟实体。
         *
         * @param rs 结果集
         * @param rowNum 行号
         * @return 虚拟实体
         * @throws SQLException JDBC 读取失败时抛出
         */
        @Override
        public T mapRow(ResultSet rs, int rowNum) throws SQLException {
            T entity = newEntity();
            ResultSetMetaData metaData = rs.getMetaData();
            for (int index = 1; index <= metaData.getColumnCount(); index++) {
                String columnLabel = metaData.getColumnLabel(index);
                int jdbcType = metaData.getColumnType(index);
                Object value;
                if (jdbcType == Types.CLOB || jdbcType == Types.NCLOB) {
                    value = rs.getString(index);
                } else if (jdbcType == Types.BLOB) {
                    value = rs.getBytes(index);
                } else {
                    value = JdbcLobMaterializer.materialize(rs.getObject(index));
                }
                // 使用 columnLabel 兼容未来 SQL alias；当前 WP13 直接返回真实列名。
                entity.set(columnLabel, value);
            }
            return entity;
        }

        /**
         * 创建虚拟实体实例。
         *
         * @return 虚拟实体实例
         */
        private T newEntity() {
            try {
                return recordClass.newInstance();
            } catch (InstantiationException e) {
                throw new IllegalArgumentException("虚拟实体类型无法实例化：" + recordClass.getName(), e);
            } catch (IllegalAccessException e) {
                throw new IllegalArgumentException("虚拟实体构造方法不可访问：" + recordClass.getName(), e);
            }
        }
    }
}
