package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.stage.sync.SyncTableColumnSupport;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 默认对象清理器，按同步定义选择对象 ID 或本次 Reader 过滤列分批删除源库业务数据。
 *
 * @author by AI.Coding
 * @date 2026-05-26
 */
public class DefaultObjectCleaner implements ObjectCleaner, SyncTableColumnSupport {

    /** 默认批量清理大小。 */
    private static final int DEFAULT_BATCH_SIZE = 500;
    /** 默认单次 JDBC batch 包含的删除分组数。 */
    private static final int DEFAULT_JDBC_BATCH_GROUP_SIZE = 10;
    /** 控制表前缀。 */
    private static final String CONTROL_TABLE_PREFIX = "DT_TRANSFER_";
    /** 默认查询超时秒数，0 表示沿用 JDBC 驱动默认行为。 */
    private static final int DEFAULT_QUERY_TIMEOUT_SECONDS = 0;

    /** 源库数据源。 */
    private final DataSource dataSource;
    /** 数据库类型解析器。 */
    private final DatabaseResolver databaseResolver = new DatabaseResolver();
    /** 同步定义白名单。 */
    private final Map<String, TransferObjectDefinition<?>> definitions;
    /** 批量清理大小。 */
    private final int batchSize;
    /** 单次 JDBC batch 包含的删除分组数。 */
    private final int jdbcBatchGroupSize;
    /** 清理 SQL 查询超时秒数。 */
    private final int queryTimeoutSeconds;
    /** 对象 ID 编解码器。 */
    private final RootIdsCodec rootIdsCodec = new RootIdsCodec();
    /** 业务表清理列 JDBC 类型缓存。 */
    private final Map<String, Integer> columnJdbcTypes = new ConcurrentHashMap<String, Integer>();

    /**
     * 创建默认对象清理器。
     *
     * @param sourceDataSource 源库数据源
     * @param definitions 同步定义列表（内部按 objectType 转为 Map）
     * @param batchSize 批量清理大小
     */
    public DefaultObjectCleaner(DataSource sourceDataSource,
            List<? extends TransferObjectDefinition<?>> definitions,
            int batchSize) {
        this(sourceDataSource, definitions, batchSize, DEFAULT_QUERY_TIMEOUT_SECONDS);
    }

    /**
     * 创建默认对象清理器。
     *
     * @param sourceDataSource 源库数据源
     * @param definitions 同步定义列表（内部按 objectType 转为 Map）
     * @param batchSize 批量清理大小
     * @param queryTimeoutSeconds 清理 SQL 查询超时秒数，非正数表示使用驱动默认值
     */
    public DefaultObjectCleaner(DataSource sourceDataSource,
            List<? extends TransferObjectDefinition<?>> definitions,
            int batchSize, int queryTimeoutSeconds) {
        this(sourceDataSource, definitions, batchSize, queryTimeoutSeconds, DEFAULT_JDBC_BATCH_GROUP_SIZE);
    }

    /**
     * 创建可指定 JDBC batch 分组数的默认对象清理器。
     *
     * @param sourceDataSource 源库数据源
     * @param definitions 同步定义列表（内部按 objectType 转为 Map）
     * @param batchSize 批量清理大小
     * @param queryTimeoutSeconds 清理 SQL 查询超时秒数，非正数表示使用驱动默认值
     * @param jdbcBatchGroupSize 单次 executeBatch 包含的删除分组数
     */
    DefaultObjectCleaner(DataSource sourceDataSource,
            List<? extends TransferObjectDefinition<?>> definitions,
            int batchSize, int queryTimeoutSeconds, int jdbcBatchGroupSize) {
        this.dataSource = sourceDataSource;
        // 将 List 按 objectType 转为 LinkedHashMap，与原 Registry 查找行为一致。
        this.definitions = new LinkedHashMap<String, TransferObjectDefinition<?>>();
        if (!CollectionUtils.isEmpty(definitions)) {
            for (TransferObjectDefinition<?> definition : definitions) {
                if (Objects.nonNull(definition) && StringUtils.hasText(definition.getObjectType())) {
                    // 无模块定义场景允许 Cleaner 以空白名单启动，具体清理请求会被 validate 拒绝。
                    this.definitions.put(definition.getObjectType(), definition);
                }
            }
        }
        this.batchSize = batchSize < 1 ? DEFAULT_BATCH_SIZE : batchSize;
        this.queryTimeoutSeconds = Math.max(queryTimeoutSeconds, DEFAULT_QUERY_TIMEOUT_SECONDS);
        this.jdbcBatchGroupSize = jdbcBatchGroupSize < 1
                ? DEFAULT_JDBC_BATCH_GROUP_SIZE : jdbcBatchGroupSize;
    }

    /**
     * 清理单个对象明细范围内的源库业务数据。
     *
     * @param request 清理请求
     * @return 清理结果
     */
    @Override
    public ObjectCleanResult clean(ObjectCleanRequest request) {
        String validationError = validate(request);
        if (StringUtils.hasText(validationError)) {
            return ObjectCleanResult.failed(validationError);
        }
        if (request.getItem() != null) {
            return cleanItemSegment(request);
        }
        return cleanStandaloneRequest(request);
    }

    /** 按Item检查点执行一个事务分段。 */
    private ObjectCleanResult cleanItemSegment(ObjectCleanRequest request) {
        ItemControl item = request.getItem();
        TransferObjectDefinition<?> definition = definitions.get(item.getObjectType());
        boolean columnClean = definition.isCleanByFilterColumn();
        if (columnClean && !StringUtils.hasText(item.getFilterColumn())) {
            return ObjectCleanResult.failed(item.getObjectType() + "过滤列清理的列名不能为空");
        }
        if (columnClean && valueOrZero(item.getReadCount()) == 0) {
            return finishEmptyItem(item, true);
        }
        List<Long> allValues = rootIdsCodec.decode(columnClean ? item.getFilterValues() : item.getObjectIds());
        int cleanOffset = valueOrZero(item.getCleanOffset());
        if (cleanOffset < 0 || cleanOffset > allValues.size()) {
            return ObjectCleanResult.failed("清理进度越界：offset=" + cleanOffset + ", cleanValues=" + allValues.size());
        }
        if (allValues.isEmpty()) {
            return finishEmptyItem(item, columnClean);
        }
        if (cleanOffset == allValues.size()) {
            return ObjectCleanResult.failed("清理进度已完成但item状态未完成");
        }

        int transactionSize = request.getTransactionSize() > 0
                ? request.getTransactionSize() : allValues.size();
        int nextOffset = Math.min(cleanOffset + transactionSize, allValues.size());
        List<Long> chunkValues = new ArrayList<Long>(allValues.subList(cleanOffset, nextOffset));
        String cleanColumn = columnClean ? item.getFilterColumn() : "ID";
        String encodedChunkValues = rootIdsCodec.encode(chunkValues);
        if (columnClean) {
            request.setFilterValues(encodedChunkValues);
        } else {
            request.setObjectIds(encodedChunkValues);
        }
        ObjectCleanResult result = cleanByColumn(request, cleanColumn,
                encodedChunkValues, !columnClean);
        if (result.hasFailure()) {
            return result;
        }

        int cumulativeCleanCount = valueOrZero(item.getCleanCount()) + result.getCleanCount();
        boolean finalChunk = nextOffset == allValues.size();
        if (columnClean && !isValidColumnCleanCount(item, cumulativeCleanCount, finalChunk)) {
            return ObjectCleanResult.retryableFailure(item.getObjectType()
                    + "过滤列清理总量不一致：offset=" + nextOffset
                    + ", cleanValues=" + allValues.size()
                    + ", cleanCount=" + cumulativeCleanCount
                    + ", readCount=" + valueOrZero(item.getReadCount()));
        }
        item.setCleanOffset(nextOffset);
        item.setCleanCount(cumulativeCleanCount);
        item.setCleanStatus(finalChunk
                ? ItemCleanStatus.CLEANED.name() : ItemCleanStatus.NOT_CLEANED.name());
        item.setFailReason(null);
        return result;
    }

    /** 处理无清理条件的Item。 */
    private ObjectCleanResult finishEmptyItem(ItemControl item, boolean columnClean) {
        if (columnClean && valueOrZero(item.getReadCount()) > 0) {
            return ObjectCleanResult.failed("过滤列清理值不能为空");
        }
        item.setCleanStatus(ItemCleanStatus.SKIPPED.name());
        item.setFailReason(null);
        return ObjectCleanResult.skipped();
    }

    /** 校验属性Clean累计删除行数。 */
    private boolean isValidColumnCleanCount(ItemControl item, int cumulativeCleanCount, boolean finalChunk) {
        int readCount = valueOrZero(item.getReadCount());
        return cumulativeCleanCount <= readCount && (!finalChunk || cumulativeCleanCount == readCount);
    }

    /** 执行不带Item检查点的低层独立清理请求。 */
    private ObjectCleanResult cleanStandaloneRequest(ObjectCleanRequest request) {
        if (request != null && StringUtils.hasText(request.getFilterColumn())) {
            return cleanByColumn(request, request.getFilterColumn(), request.getFilterValues(), false);
        }
        return cleanByColumn(request, "ID", request.getObjectIds(), true);
    }

    /** 将可空整数转换为非空值。 */
    private int valueOrZero(Integer value) {
        return value == null ? 0 : value.intValue();
    }

    /**
     * 按指定数据库列和值范围清理业务数据。
     *
     * @param request 清理请求
     * @param filterColumn 数据库过滤列名
     * @param encodedValues 逗号分隔过滤值
     * @param validateInputCount 是否校验删除数等于输入值数量
     * @return 清理结果
     */
    private ObjectCleanResult cleanByColumn(ObjectCleanRequest request, String filterColumn,
            String encodedValues, boolean validateInputCount) {
        String validationError = validate(request);
        if (StringUtils.hasText(validationError)) {
            return ObjectCleanResult.failed(validationError);
        }
        List<Long> cleanValues = rootIdsCodec.decode(encodedValues);
        if (CollectionUtils.isEmpty(cleanValues)) {
            return ObjectCleanResult.skipped();
        }
        try {
            TransferObjectDefinition<?> definition = definitions.get(request.getObjectType());
            String cleanColumn = resolveCleanColumn(request.getTableName(), filterColumn);
            int cleanCount = deleteByChunks(request, cleanColumn, cleanValues);
            if (validateInputCount && definition.isSharedCleanCountIgnored()) {
                // 共享对象允许其他 item 先删除；账本记录本 item 已成功处理的 ID 数，避免依赖驱动不稳定的影响行数。
                return ObjectCleanResult.cleaned(cleanValues.size());
            }
            if (validateInputCount && cleanCount != cleanValues.size()) {
                // DELETE与Item进度处于同一事务；影响行数不一致时事务会整体回滚。
                // 将瞬时不一致留在分段内有限重试，避免升级成整个 Batch 重复执行。
                return ObjectCleanResult.retryableFailure("清理数量不一致：objectIds="
                        + cleanValues.size() + ", cleanCount=" + cleanCount);
            }
            return ObjectCleanResult.cleaned(cleanCount);
        } catch (SQLException e) {
            String failReason = request.getObjectType() + "清理失败：" + describeSqlFailure(e);
            return isRetryableSqlFailure(e)
                    ? ObjectCleanResult.retryableFailure(failReason)
                    : ObjectCleanResult.failed(failReason);
        } catch (RuntimeException e) {
            return ObjectCleanResult.failed(request.getObjectType() + "清理失败：" + e.getClass().getSimpleName());
        }
    }

    /** 保留数据库错误码和最深层消息，便于区分死锁、超时与驱动返回异常。 */
    private String describeSqlFailure(SQLException error) {
        SQLException deepest = error;
        SQLException next = error.getNextException();
        while (Objects.nonNull(next)) {
            deepest = next;
            next = next.getNextException();
        }
        String message = deepest.getMessage();
        String normalized = Objects.isNull(message) ? "" : message.replace('\r', ' ').replace('\n', ' ');
        if (normalized.length() > 200) {
            normalized = normalized.substring(0, 200);
        }
        return deepest.getClass().getSimpleName() + "，sqlState=" + deepest.getSQLState()
                + "，errorCode=" + deepest.getErrorCode()
                + (normalized.isEmpty() ? "" : "，原因=" + normalized);
    }

    /** 判断异常链是否属于事务回滚后可安全重试的锁、死锁或序列化冲突。 */
    private boolean isRetryableSqlFailure(SQLException error) {
        SQLException current = error;
        while (Objects.nonNull(current)) {
            String sqlState = current.getSQLState();
            if (StringUtils.hasText(sqlState)
                    && (sqlState.startsWith("40") || "55P03".equalsIgnoreCase(sqlState))) {
                return true;
            }
            int errorCode = current.getErrorCode();
            if (errorCode == 54 || errorCode == 60 || errorCode == 1205 || errorCode == 1213
                    || errorCode == 1222 || errorCode == -271) {
                return true;
            }
            String message = current.getMessage();
            if (StringUtils.hasText(message) && containsRetryableLockMessage(message)) {
                return true;
            }
            SQLException next = current.getNextException();
            if (Objects.equals(current, next)) {
                break;
            }
            current = next;
        }
        return false;
    }

    /** 兼容未提供标准 SQLState/错误码的数据库驱动锁错误消息。 */
    private boolean containsRetryableLockMessage(String message) {
        String normalized = message.toLowerCase(Locale.ENGLISH);
        return normalized.contains("deadlock")
                || normalized.contains("lock wait timeout")
                || normalized.contains("lock timeout")
                || normalized.contains("record is locked")
                || normalized.contains("record locked")
                || normalized.contains("could not obtain lock")
                || normalized.contains("resource busy")
                || normalized.contains("记录已锁定")
                || normalized.contains("锁等待超时")
                || normalized.contains("锁超时")
                || normalized.contains("死锁");
    }

    /**
     * 校验清理请求。
     *
     * @param request 清理请求
     * @return 失败原因，空表示校验通过
     */
    private String validate(ObjectCleanRequest request) {
        if (Objects.isNull(request)) {
            return "清理请求不能为空";
        }
        if (!StringUtils.hasText(request.getObjectType())) {
            return "清理对象类型不能为空";
        }
        if (!StringUtils.hasText(request.getTableName())) {
            return request.getObjectType() + "清理表名不能为空";
        }
        if (request.getTableName().startsWith(CONTROL_TABLE_PREFIX)) {
            return request.getObjectType() + "拒绝清理控制表";
        }
        TransferObjectDefinition<?> definition = definitions.get(request.getObjectType());
        if (Objects.isNull(definition)) {
            return request.getObjectType() + "不在WP6清理范围";
        }
        if (!Objects.equals(definition.getTableName(), request.getTableName())) {
            return request.getObjectType() + "清理表名与Sync定义不一致";
        }
        return null;
    }

    /**
     * 按批量大小分片删除源库业务数据。
     *
     * @param request 清理请求
     * @param objectIds 对象 ID 集合
     * @return 清理数量
     * @throws SQLException JDBC 删除执行失败
     */
    private int deleteByChunks(ObjectCleanRequest request, String cleanColumn,
            List<Long> cleanValues) throws SQLException {
        List<List<Long>> chunks = splitChunks(cleanValues);
        int jdbcType = resolveColumnJdbcType(request.getTableName(), cleanColumn);
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            if (shouldUseNumericLiteralDelete(connection, jdbcType)) {
                return executeLiteralDeleteChunks(connection, request.getTableName(), cleanColumn, chunks);
            }
            return executeDeleteChunks(connection, request.getTableName(), cleanColumn, chunks, jdbcType);
        } finally {
            // 必须通过 DataSourceUtils 释放，确保 Clean 复用 Spring 绑定的 item 事务连接。
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    /**
     * 达梦数值ID使用数字字面量DELETE，绕开大量绑定变量IN的性能退化。
     */
    private int executeLiteralDeleteChunks(Connection connection, String tableName,
            String cleanColumn, List<List<Long>> chunks) throws SQLException {
        int cleanCount = 0;
        Statement statement = connection.createStatement();
        try {
            if (queryTimeoutSeconds > 0) {
                statement.setQueryTimeout(queryTimeoutSeconds);
            }
            for (List<Long> chunk : chunks) {
                cleanCount += statement.executeUpdate(buildLiteralDeleteSql(tableName, cleanColumn, chunk));
            }
            return cleanCount;
        } finally {
            statement.close();
        }
    }

    /** 判断当前清理是否应使用达梦数值字面量路径。 */
    protected boolean shouldUseNumericLiteralDelete(Connection connection, int idJdbcType) {
        return isNumericType(idJdbcType) && databaseResolver.resolve(connection) == DatabaseType.DM;
    }

    /** 判断JDBC类型是否为可安全渲染Long字面量的数值类型。 */
    private boolean isNumericType(int jdbcType) {
        return jdbcType == Types.TINYINT || jdbcType == Types.SMALLINT || jdbcType == Types.INTEGER
                || jdbcType == Types.BIGINT || jdbcType == Types.NUMERIC || jdbcType == Types.DECIMAL
                || jdbcType == Types.REAL || jdbcType == Types.FLOAT || jdbcType == Types.DOUBLE;
    }
    /**
     * 执行完整分片 JDBC batch 和尾分片删除。
     *
     * @param connection 源库事务连接
     * @param tableName 表名
     * @param chunks ID 分片
     * @return 实际删除数量
     * @throws SQLException JDBC 删除执行失败
     */
    private int executeDeleteChunks(Connection connection, String tableName, String cleanColumn,
            List<List<Long>> chunks, int jdbcType) throws SQLException {
        List<List<Long>> fullChunks = new ArrayList<List<Long>>();
        List<Long> tailChunk = null;
        for (List<Long> chunk : chunks) {
            if (chunk.size() == batchSize) {
                fullChunks.add(chunk);
            } else {
                tailChunk = chunk;
            }
        }

        int cleanCount = executeFullChunks(connection, tableName, cleanColumn, fullChunks, jdbcType);
        if (CollectionUtils.isEmpty(tailChunk)) {
            return cleanCount;
        }
        return cleanCount + executeSingleChunk(connection, tableName, cleanColumn, tailChunk, jdbcType);
    }

    /**
     * 使用固定占位符 PreparedStatement 批量执行完整分片。
     *
     * @param connection 源库事务连接
     * @param tableName 表名
     * @param chunks 完整 ID 分片
     * @return 实际删除数量
     * @throws SQLException JDBC 删除执行失败
     */
    private int executeFullChunks(Connection connection, String tableName, String cleanColumn,
            List<List<Long>> chunks, int jdbcType) throws SQLException {
        if (CollectionUtils.isEmpty(chunks)) {
            return 0;
        }
        if (chunks.size() == 1) {
            // 单个分片没有减少网络往返的收益，直接执行可避免 executeBatch 额外开销。
            return executeSingleChunk(connection, tableName, cleanColumn, chunks.get(0), jdbcType);
        }

        PreparedStatement statement = prepareDeleteStatement(connection, tableName, cleanColumn, batchSize);
        try {
            int cleanCount = 0;
            int pendingGroupCount = 0;
            for (List<Long> chunk : chunks) {
                bindIds(statement, chunk, jdbcType);
                statement.addBatch();
                pendingGroupCount++;
                if (pendingGroupCount == jdbcBatchGroupSize) {
                    cleanCount += sumBatchUpdateCounts(statement.executeBatch(), pendingGroupCount);
                    statement.clearBatch();
                    pendingGroupCount = 0;
                }
            }
            if (pendingGroupCount > 0) {
                cleanCount += sumBatchUpdateCounts(statement.executeBatch(), pendingGroupCount);
            }
            return cleanCount;
        } finally {
            statement.close();
        }
    }

    /**
     * 执行单个 ID 分片删除。
     *
     * @param connection 源库事务连接
     * @param tableName 表名
     * @param ids ID 分片
     * @return 实际删除数量
     * @throws SQLException JDBC 删除执行失败
     */
    private int executeSingleChunk(Connection connection, String tableName, String cleanColumn,
            List<Long> ids, int jdbcType) throws SQLException {
        PreparedStatement statement = prepareDeleteStatement(connection, tableName, cleanColumn, ids.size());
        try {
            bindIds(statement, ids, jdbcType);
            return statement.executeUpdate();
        } finally {
            statement.close();
        }
    }

    /**
     * 创建带超时设置的位置参数删除语句。
     *
     * @param connection 源库事务连接
     * @param tableName 表名
     * @param parameterCount ID 参数数量
     * @return 删除 PreparedStatement
     * @throws SQLException PreparedStatement 创建失败
     */
    private PreparedStatement prepareDeleteStatement(Connection connection, String tableName,
            String cleanColumn, int parameterCount) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(
                buildDeleteSql(tableName, cleanColumn, parameterCount));
        if (queryTimeoutSeconds > 0) {
            // Clean 异步执行必须保留单条 SQL 超时边界，避免数据库异常导致任务永久等待。
            statement.setQueryTimeout(queryTimeoutSeconds);
        }
        return statement;
    }

    /**
     * 绑定删除分片 ID。
     *
     * @param statement 删除 PreparedStatement
     * @param ids ID 分片
     * @throws SQLException 参数绑定失败
     */
    private void bindIds(PreparedStatement statement, List<Long> ids, int idJdbcType) throws SQLException {
        for (int index = 0; index < ids.size(); index++) {
            if (isCharacterType(idJdbcType)) {
                statement.setString(index + 1, String.valueOf(ids.get(index)));
            } else {
                statement.setLong(index + 1, ids.get(index));
            }
        }
    }

    /** 校验并返回用于清理的数据库列名。 */
    protected String resolveCleanColumn(String tableName, String filterColumn) {
        if (!StringUtils.hasText(filterColumn)) {
            throw new IllegalArgumentException("清理列名不能为空");
        }
        String cleanColumn = normalizeIdentifier(filterColumn, "清理列名不能为空");
        resolveColumnJdbcType(tableName, cleanColumn);
        return cleanColumn;
    }

    /** 解析并缓存业务表清理列 JDBC 类型。 */
    protected int resolveColumnJdbcType(String tableName, String columnName) {
        String normalizedTableName = normalizeIdentifier(tableName, "清理表名不能为空");
        String normalizedColumnName = normalizeIdentifier(columnName, "清理字段不能为空");
        String cacheKey = normalizedTableName + "." + normalizedColumnName;
        Integer cached = columnJdbcTypes.get(cacheKey);
        if (Objects.nonNull(cached)) {
            return cached;
        }
        Integer jdbcType = loadColumnJdbcTypes(dataSource, normalizedTableName).get(normalizedColumnName);
        if (Objects.isNull(jdbcType)) {
            throw new IllegalArgumentException("清理表缺少字段：" + normalizedTableName + "." + normalizedColumnName);
        }
        columnJdbcTypes.put(cacheKey, jdbcType);
        return jdbcType;
    }

    /**
     * 判断 JDBC 类型是否为字符类型。
     *
     * @param jdbcType JDBC 类型
     * @return true 表示字符类型
     */
    private boolean isCharacterType(int jdbcType) {
        return jdbcType == Types.CHAR || jdbcType == Types.VARCHAR || jdbcType == Types.LONGVARCHAR
                || jdbcType == Types.NCHAR || jdbcType == Types.NVARCHAR || jdbcType == Types.LONGNVARCHAR;
    }

    /**
     * 汇总 JDBC batch 删除数量。
     *
     * @param updateCounts JDBC batch 返回值
     * @param expectedGroupCount 预期删除分组数
     * @return 实际删除数量
     * @throws SQLException 批量结果不完整、失败或无法提供精确影响行数
     */
    private int sumBatchUpdateCounts(int[] updateCounts, int expectedGroupCount) throws SQLException {
        if (Objects.isNull(updateCounts) || updateCounts.length != expectedGroupCount) {
            throw new SQLException("批量删除结果数量不一致");
        }
        int cleanCount = 0;
        for (int updateCount : updateCounts) {
            if (updateCount == Statement.SUCCESS_NO_INFO) {
                // Clean 必须严格校验删除数量，不能像 INSERT 一样按尝试数量推算成功。
                throw new SQLException("批量删除驱动未返回精确影响行数");
            }
            if (updateCount == Statement.EXECUTE_FAILED) {
                throw new SQLException("批量删除存在失败分组");
            }
            if (updateCount < 0) {
                throw new SQLException("批量删除返回非法影响行数");
            }
            cleanCount += updateCount;
        }
        return cleanCount;
    }

    /**
     * 构造位置参数删除 SQL。
     *
     * @param tableName 表名
     * @param parameterCount ID 参数数量
     * @return 删除 SQL
     */
    private String buildDeleteSql(String tableName, String cleanColumn, int parameterCount) {
        StringBuilder sql = new StringBuilder("delete from ").append(tableName)
                .append(" where ").append(cleanColumn).append(" in (");
        for (int index = 0; index < parameterCount; index++) {
            if (index > 0) {
                sql.append(',');
            }
            sql.append('?');
        }
        return sql.append(')').toString();
    }

    /** 构造只包含Long数字字面量的达梦DELETE SQL。 */
    private String buildLiteralDeleteSql(String tableName, String cleanColumn, List<Long> ids) {
        StringBuilder sql = new StringBuilder("delete from ").append(tableName)
                .append(" where ").append(cleanColumn).append(" in (");
        for (int index = 0; index < ids.size(); index++) {
            if (index > 0) {
                sql.append(',');
            }
            sql.append(ids.get(index).longValue());
        }
        return sql.append(')').toString();
    }

    /**
     * 按批量大小拆分 ID 集合。
     *
     * @param objectIds 对象 ID 集合
     * @return 分片列表
     */
    private List<List<Long>> splitChunks(List<Long> objectIds) {
        List<List<Long>> chunks = new ArrayList<List<Long>>();
        for (int fromIndex = 0; fromIndex < objectIds.size(); fromIndex += batchSize) {
            int toIndex = Math.min(fromIndex + batchSize, objectIds.size());
            chunks.add(new ArrayList<Long>(objectIds.subList(fromIndex, toIndex)));
        }
        return chunks;
    }
}
