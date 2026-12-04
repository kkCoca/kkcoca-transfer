package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 默认对象清理器测试，验证原生 JDBC 批量删除和源库清理安全边界。
 *
 * @author by AI.Coding
 * @date 2026-07-11
 */
public class DefaultObjectCleanerTest {

    /**
     * 空 objectIds 应跳过且不访问数据库。
     */
    @Test
    public void emptyObjectIdsShouldBeSkippedWithoutDelete() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", ""));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(ItemCleanStatus.SKIPPED, result.getCleanStatus());
        Assert.assertEquals(0, dataSource.getConnectionCount());
    }

    /** 属性清理Item未读取到数据时应跳过，不解析过滤值或访问数据库。 */
    @Test
    public void emptyPropertyItemShouldBeSkippedWithoutDelete() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 500, 10);
        ItemControl item = new ItemControl();
        item.setId(1L);
        item.setObjectType(CleanerTestDefinitions.affair().getObjectType());
        item.setTableName("CTP_AFFAIR");
        item.setFilterColumn("OBJECT_ID");
        item.setFilterValues("1,2,3");
        item.setReadCount(0);

        ObjectCleanResult result = cleaner.clean(ObjectCleanRequest.fromItem(item, 5000));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(ItemCleanStatus.SKIPPED, result.getCleanStatus());
        Assert.assertEquals(ItemCleanStatus.SKIPPED.name(), item.getCleanStatus());
        Assert.assertEquals(0, dataSource.getConnectionCount());
    }

    /**
     * 多个完整分片应通过一次 executeBatch 执行，尾分片单独执行。
     */
    @Test
    public void validObjectIdsShouldUseBatchAndTailUpdate() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2,3,4,5"));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(ItemCleanStatus.CLEANED, result.getCleanStatus());
        Assert.assertEquals(5, result.getCleanCount());
        Assert.assertEquals(1, dataSource.getExecuteBatchCount());
        Assert.assertEquals(1, dataSource.getExecuteUpdateCount());
        Assert.assertEquals(Arrays.asList(2, 2), dataSource.getBatchChunkSizes());
        Assert.assertEquals(Arrays.asList(2, 1), dataSource.getPreparedParameterCounts());
    }

    /**
     * 完整分片数量超过 JDBC batch 分组上限时应分次发送。
     */
    @Test
    public void fullChunksShouldFlushByJdbcBatchGroupSize() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 2);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2,3,4,5,6,7,8,9"));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(9, result.getCleanCount());
        Assert.assertEquals(2, dataSource.getExecuteBatchCount());
        Assert.assertEquals(Arrays.asList(2, 2), dataSource.getBatchExecutionGroupCounts());
        Assert.assertEquals(1, dataSource.getExecuteUpdateCount());
    }

    /**
     * 单个分片没有批量收益，应直接使用 executeUpdate。
     */
    @Test
    public void singleChunkShouldUseExecuteUpdate() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2"));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(0, dataSource.getExecuteBatchCount());
        Assert.assertEquals(1, dataSource.getExecuteUpdateCount());
    }

    /**
     * 查询超时应设置到每个原生 PreparedStatement。
     */
    @Test
    public void queryTimeoutShouldBeAppliedToPreparedStatement() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10, 15);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2,3,4,5"));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(Arrays.asList(15, 15), dataSource.getQueryTimeouts());
    }

    /**
     * 达梦数值型 ID 应按分片生成纯数字字面量 DELETE，绕开大量绑定变量性能退化。
     */
    @Test
    public void dmNumericIdsShouldUseLiteralDeleteByChunks() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10, 15,
                Types.BIGINT, null);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(),
                "COL_SUMMARY", "1,2,3,4,5"));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(5, result.getCleanCount());
        Assert.assertEquals(0, dataSource.getExecuteBatchCount());
        Assert.assertEquals(3, dataSource.getExecuteUpdateCount());
        Assert.assertTrue(dataSource.getPreparedParameterCounts().isEmpty());
        Assert.assertEquals(Arrays.asList(
                "delete from COL_SUMMARY where ID in (1,2)",
                "delete from COL_SUMMARY where ID in (3,4)",
                "delete from COL_SUMMARY where ID in (5)"),
                dataSource.getExecutedSqls());
        Assert.assertEquals(Arrays.asList(15), dataSource.getQueryTimeouts());
    }

    /**
     * 达梦字符型 ID 不得渲染为数字字面量，应保留 PreparedStatement 参数绑定。
     */
    @Test
    public void dmCharacterIdsShouldKeepPreparedStatement() {
        RecordingDataSource dataSource = new RecordingDataSource();
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10, 0,
                Types.VARCHAR, null);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(),
                "COL_SUMMARY", "1,2"));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(Arrays.asList(2), dataSource.getPreparedParameterCounts());
        Assert.assertTrue(dataSource.getExecutedSqls().isEmpty());
    }

    /**
     * JDBC 驱动无法返回精确批量影响数时应失败，不能推算清理数量。
     */
    @Test
    public void successNoInfoShouldFail() {
        RecordingDataSource dataSource = new RecordingDataSource();
        dataSource.addBatchResult(Statement.SUCCESS_NO_INFO, Statement.SUCCESS_NO_INFO);
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2,3,4"));

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(ItemCleanStatus.FAILED, result.getCleanStatus());
    }

    /** 标准事务回滚 SQLState 应标记为可重试，供分段执行器原地恢复。 */
    @Test
    public void transactionRollbackSqlStateShouldBeRetryable() {
        RecordingDataSource dataSource = new RecordingDataSource();
        dataSource.setExecuteFailure(new SQLException("deadlock victim", "40001", 1205));
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2"));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.isRetryable());
    }

    /** 数据格式等确定性 SQL 错误不得进入锁冲突重试。 */
    @Test
    public void nonTransientSqlFailureShouldNotBeRetryable() {
        RecordingDataSource dataSource = new RecordingDataSource();
        dataSource.setExecuteFailure(new SQLException("data too long", "22001", 0));
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2"));

        Assert.assertTrue(result.hasFailure());
        Assert.assertFalse(result.isRetryable());
    }

    /**
     * JDBC batch 中存在失败分组时应返回失败。
     */
    @Test
    public void executeFailedShouldFail() {
        RecordingDataSource dataSource = new RecordingDataSource();
        dataSource.addBatchResult(2, Statement.EXECUTE_FAILED);
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1,2,3,4"));

        Assert.assertTrue(result.hasFailure());
    }

    /**
     * 控制表应被拒绝清理。
     */
    @Test
    public void controlTableShouldBeRejected() {
        DefaultObjectCleaner cleaner = createCleaner(new RecordingDataSource(), 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "DT_TRANSFER_ITEM", "1"));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("控制表"));
    }

    /**
     * 未知对象应被拒绝清理。
     */
    @Test
    public void unknownObjectShouldBeRejected() {
        DefaultObjectCleaner cleaner = createCleaner(new RecordingDataSource(), 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest("UnknownObject", "UNKNOWN_TABLE", "1"));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("清理范围"));
    }

    /**
     * 表名与 Sync 定义不一致应被拒绝清理。
     */
    @Test
    public void tableMismatchShouldBeRejected() {
        DefaultObjectCleaner cleaner = createCleaner(new RecordingDataSource(), 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "CTP_AFFAIR", "1"));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("不一致"));
    }

    /**
     * 清理数量不一致应返回失败。
     */
    @Test
    public void cleanCountMismatchShouldFail() {
        RecordingDataSource dataSource = new RecordingDataSource();
        dataSource.setAffectedRowsPerUpdate(0);
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.root().getObjectType(), "COL_SUMMARY", "1"));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("清理数量不一致"));
        Assert.assertTrue("数量不一致应分类为可重试失败", result.isRetryable());
    }

    /**
     * 共享对象清理应按成功处理的输入 ID 数记账，不依赖驱动影响行数。
     */
    @Test
    public void sharedObjectCleanCountMismatchShouldBeIgnored() {
        RecordingDataSource dataSource = new RecordingDataSource();
        dataSource.setAffectedRowsPerUpdate(0);
        DefaultObjectCleaner cleaner = createCleaner(dataSource, 2, 10);

        ObjectCleanResult result = cleaner.clean(createRequest(
                CleanerTestDefinitions.shared().getObjectType(),
                "WF_TEMPLETE_SHADOW_XML", "1,2,3"));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(ItemCleanStatus.CLEANED, result.getCleanStatus());
        Assert.assertEquals(3, result.getCleanCount());
        Assert.assertEquals(2, dataSource.getExecuteUpdateCount());
    }

    /**
     * 创建清理器。
     *
     * @param dataSource 记录 JDBC 调用的数据源
     * @param batchSize 单条 DELETE 的 ID 数量
     * @param jdbcBatchGroupSize 单次 executeBatch 的删除分组数
     * @return 清理器
     */
    private DefaultObjectCleaner createCleaner(RecordingDataSource dataSource,
            int batchSize, int jdbcBatchGroupSize) {
        return createCleaner(dataSource, batchSize, jdbcBatchGroupSize, 0);
    }

    /**
     * 创建带查询超时的清理器。
     *
     * @param dataSource 记录 JDBC 调用的数据源
     * @param batchSize 单条 DELETE 的 ID 数量
     * @param jdbcBatchGroupSize 单次 executeBatch 的删除分组数
     * @param queryTimeoutSeconds 查询超时秒数
     * @return 清理器
     */
    private DefaultObjectCleaner createCleaner(RecordingDataSource dataSource,
            int batchSize, int jdbcBatchGroupSize, int queryTimeoutSeconds) {
        return createCleaner(dataSource, batchSize, jdbcBatchGroupSize,
                queryTimeoutSeconds, Types.BIGINT, false);
    }

    /** 创建可指定 ID 类型和达梦字面量路径的清理器。 */
    private DefaultObjectCleaner createCleaner(RecordingDataSource dataSource,
            int batchSize, int jdbcBatchGroupSize, int queryTimeoutSeconds,
            final int idJdbcType, final Boolean useNumericLiteralDelete) {
        List<TransferObjectDefinition<?>> definitions = new ArrayList<TransferObjectDefinition<?>>(CleanerTestDefinitions.all());
        return new DefaultObjectCleaner(dataSource, definitions, batchSize,
                queryTimeoutSeconds, jdbcBatchGroupSize) {
            @Override
            protected String resolveCleanColumn(String tableName, String logicalFieldName) {
                return "ID";
            }

            @Override
            protected int resolveColumnJdbcType(String tableName, String columnName) {
                return idJdbcType;
            }

            @Override
            protected boolean shouldUseNumericLiteralDelete(Connection connection,
                    int jdbcType) {
                if (Objects.isNull(useNumericLiteralDelete)) {
                    return super.shouldUseNumericLiteralDelete(connection, jdbcType);
                }
                return useNumericLiteralDelete.booleanValue();
            }
        };
    }

    /**
     * 创建清理请求。
     *
     * @param objectType 对象类型
     * @param tableName 表名
     * @param objectIds 对象 ID 文本
     * @return 清理请求
     */
    private ObjectCleanRequest createRequest(String objectType, String tableName, String objectIds) {
        ObjectCleanRequest request = new ObjectCleanRequest();
        request.setItemId(1L);
        request.setObjectType(objectType);
        request.setTableName(tableName);
        request.setObjectIds(objectIds);
        return request;
    }

    /**
     * 记录 Cleaner 原生 JDBC 调用的数据源。
     *
     * @author by AI.Coding
     * @date 2026-07-11
     */
    private static class RecordingDataSource extends AbstractDataSource {

        /** 预设的批量执行返回值。 */
        private final Deque<int[]> batchResults = new ArrayDeque<int[]>();
        /** PreparedStatement 参数数量。 */
        private final List<Integer> preparedParameterCounts = new ArrayList<Integer>();
        /** addBatch 时每个分片的参数数量。 */
        private final List<Integer> batchChunkSizes = new ArrayList<Integer>();
        /** 每次 executeBatch 包含的分组数量。 */
        private final List<Integer> batchExecutionGroupCounts = new ArrayList<Integer>();
        /** 每个 JDBC Statement 的查询超时。 */
        private final List<Integer> queryTimeouts = new ArrayList<Integer>();
        /** 普通 Statement 实际执行的 SQL。 */
        private final List<String> executedSqls = new ArrayList<String>();
        /** 获取连接次数。 */
        private int connectionCount;
        /** executeBatch 次数。 */
        private int executeBatchCount;
        /** executeUpdate 次数。 */
        private int executeUpdateCount;
        /** 单次 executeUpdate 的影响行数，负数表示按参数数量返回。 */
        private int affectedRowsPerUpdate = -1;
        /** executeBatch/executeUpdate 预设异常。 */
        private SQLException executeFailure;

        /**
         * 获取记录连接。
         *
         * @return JDBC 连接代理
         */
        @Override
        public Connection getConnection() {
            connectionCount++;
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[] {Connection.class}, new ConnectionHandler(this));
        }

        /**
         * 忽略账号密码并获取记录连接。
         *
         * @param username 用户名
         * @param password 密码
         * @return JDBC 连接代理
         */
        @Override
        public Connection getConnection(String username, String password) {
            return getConnection();
        }

        /** 增加一次预设 batch 返回值。 */
        void addBatchResult(int... results) { batchResults.addLast(results); }
        /** 设置单次 executeUpdate 影响行数。 */
        void setAffectedRowsPerUpdate(int affectedRowsPerUpdate) {
            this.affectedRowsPerUpdate = affectedRowsPerUpdate;
        }
        /** 设置执行阶段预设异常。 */
        void setExecuteFailure(SQLException executeFailure) { this.executeFailure = executeFailure; }
        /** 获取连接次数。 */
        int getConnectionCount() { return connectionCount; }
        /** 获取 executeBatch 次数。 */
        int getExecuteBatchCount() { return executeBatchCount; }
        /** 获取 executeUpdate 次数。 */
        int getExecuteUpdateCount() { return executeUpdateCount; }
        /** 获取 PreparedStatement 参数数量。 */
        List<Integer> getPreparedParameterCounts() { return preparedParameterCounts; }
        /** 获取 batch 分片参数数量。 */
        List<Integer> getBatchChunkSizes() { return batchChunkSizes; }
        /** 获取每次 batch 执行的分组数量。 */
        List<Integer> getBatchExecutionGroupCounts() { return batchExecutionGroupCounts; }
        /** 获取查询超时设置。 */
        List<Integer> getQueryTimeouts() { return queryTimeouts; }
        /** 获取普通 Statement 实际执行 SQL。 */
        List<String> getExecutedSqls() { return executedSqls; }

        /**
         * 根据 SQL 创建 PreparedStatement 代理。
         *
         * @param sql 删除 SQL
         * @return PreparedStatement 代理
         */
        PreparedStatement createPreparedStatement(String sql) {
            int parameterCount = countQuestionMarks(sql);
            preparedParameterCounts.add(parameterCount);
            return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                    new Class<?>[] {PreparedStatement.class},
                    new PreparedStatementHandler(this, parameterCount));
        }

        /** 创建普通 Statement 代理。 */
        Statement createStatement() {
            return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(),
                    new Class<?>[] {Statement.class}, new StatementHandler(this));
        }

        /** 创建达梦数据库元数据代理。 */
        DatabaseMetaData createDatabaseMetaData() {
            return (DatabaseMetaData) Proxy.newProxyInstance(DatabaseMetaData.class.getClassLoader(),
                    new Class<?>[] {DatabaseMetaData.class}, (proxy, method, args) -> {
                        if (Objects.equals("getURL", method.getName())) {
                            return "jdbc:dm://127.0.0.1:5236";
                        }
                        if (Objects.equals("getDatabaseProductName", method.getName())) {
                            return "DM DBMS";
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        /**
         * 执行记录 batch 并生成影响行数。
         *
         * @param chunkSizes 当前 batch 的分片大小
         * @return JDBC batch 返回值
         */
        int[] executeBatch(List<Integer> chunkSizes) throws SQLException {
            executeBatchCount++;
            throwExecuteFailureIfConfigured();
            batchExecutionGroupCounts.add(chunkSizes.size());
            if (!batchResults.isEmpty()) {
                return batchResults.removeFirst();
            }
            int[] results = new int[chunkSizes.size()];
            for (int index = 0; index < chunkSizes.size(); index++) {
                results[index] = chunkSizes.get(index);
            }
            return results;
        }

        /**
         * 执行单个分片并生成影响行数。
         *
         * @param parameterCount 参数数量
         * @return 影响行数
         */
        int executeUpdate(int parameterCount) throws SQLException {
            executeUpdateCount++;
            throwExecuteFailureIfConfigured();
            return affectedRowsPerUpdate < 0 ? parameterCount : affectedRowsPerUpdate;
        }

        /** 执行并记录数字字面量 DELETE。 */
        int executeLiteralUpdate(String sql) throws SQLException {
            executedSqls.add(sql);
            return executeUpdate(countLiteralIds(sql));
        }

        /** 抛出执行阶段预设异常。 */
        private void throwExecuteFailureIfConfigured() throws SQLException {
            if (Objects.nonNull(executeFailure)) {
                throw executeFailure;
            }
        }

        /** 记录查询超时。 */
        void recordQueryTimeout(int seconds) { queryTimeouts.add(seconds); }
        /** 记录 addBatch 分片大小。 */
        void recordBatchChunkSize(int size) { batchChunkSizes.add(size); }

        /**
         * 统计 SQL 位置参数数量。
         *
         * @param sql SQL 文本
         * @return 问号数量
         */
        private int countQuestionMarks(String sql) {
            int count = 0;
            for (int index = 0; index < sql.length(); index++) {
                if (sql.charAt(index) == '?') {
                    count++;
                }
            }
            return count;
        }

        /** 统计测试字面量 DELETE 的 ID 数量。 */
        private int countLiteralIds(String sql) {
            int start = sql.lastIndexOf('(');
            int end = sql.lastIndexOf(')');
            if (start < 0 || end <= start + 1) {
                return 0;
            }
            int count = 1;
            for (int index = start + 1; index < end; index++) {
                if (sql.charAt(index) == ',') {
                    count++;
                }
            }
            return count;
        }
    }

    /**
     * JDBC Connection 调用处理器。
     *
     * @author by AI.Coding
     * @date 2026-07-11
     */
    private static class ConnectionHandler implements InvocationHandler {

        /** 记录数据源。 */
        private final RecordingDataSource dataSource;

        /** 创建连接处理器。 */
        ConnectionHandler(RecordingDataSource dataSource) { this.dataSource = dataSource; }

        /**
         * 处理连接方法调用。
         *
         * @param proxy 连接代理
         * @param method 被调用方法
         * @param args 方法参数
         * @return 方法返回值
         */
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws SQLException {
            if (Objects.equals("prepareStatement", method.getName())) {
                return dataSource.createPreparedStatement((String) args[0]);
            }
            if (Objects.equals("createStatement", method.getName())) {
                return dataSource.createStatement();
            }
            if (Objects.equals("getMetaData", method.getName())) {
                return dataSource.createDatabaseMetaData();
            }
            if (Objects.equals("isClosed", method.getName())) {
                return false;
            }
            return defaultValue(method.getReturnType());
        }
    }

    /** JDBC Statement 调用处理器。 */
    private static class StatementHandler implements InvocationHandler {

        /** 记录数据源。 */
        private final RecordingDataSource dataSource;

        /** 创建 Statement 处理器。 */
        StatementHandler(RecordingDataSource dataSource) { this.dataSource = dataSource; }

        /** 处理 Statement 方法调用。 */
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws SQLException {
            String methodName = method.getName();
            if (Objects.equals("setQueryTimeout", methodName)) {
                dataSource.recordQueryTimeout((Integer) args[0]);
                return null;
            }
            if (Objects.equals("executeUpdate", methodName)) {
                return dataSource.executeLiteralUpdate((String) args[0]);
            }
            return defaultValue(method.getReturnType());
        }
    }

    /**
     * JDBC PreparedStatement 调用处理器。
     *
     * @author by AI.Coding
     * @date 2026-07-11
     */
    private static class PreparedStatementHandler implements InvocationHandler {

        /** 记录数据源。 */
        private final RecordingDataSource dataSource;
        /** 当前绑定参数。 */
        private final Map<Integer, Object> parameters = new LinkedHashMap<Integer, Object>();
        /** 当前未执行 batch 的分片大小。 */
        private final List<Integer> pendingChunkSizes = new ArrayList<Integer>();
        /** SQL 参数数量。 */
        private final int parameterCount;

        /** 创建 PreparedStatement 处理器。 */
        PreparedStatementHandler(RecordingDataSource dataSource, int parameterCount) {
            this.dataSource = dataSource;
            this.parameterCount = parameterCount;
        }

        /**
         * 处理 PreparedStatement 方法调用。
         *
         * @param proxy PreparedStatement 代理
         * @param method 被调用方法
         * @param args 方法参数
         * @return 方法返回值
         */
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws SQLException {
            String methodName = method.getName();
            if (Objects.equals("setLong", methodName)
                    || Objects.equals("setString", methodName)) {
                parameters.put((Integer) args[0], args[1]);
                return null;
            }
            if (Objects.equals("setQueryTimeout", methodName)) {
                dataSource.recordQueryTimeout((Integer) args[0]);
                return null;
            }
            if (Objects.equals("addBatch", methodName)) {
                validateParameterCount();
                pendingChunkSizes.add(parameters.size());
                dataSource.recordBatchChunkSize(parameters.size());
                parameters.clear();
                return null;
            }
            if (Objects.equals("executeBatch", methodName)) {
                int[] results = dataSource.executeBatch(new ArrayList<Integer>(pendingChunkSizes));
                pendingChunkSizes.clear();
                return results;
            }
            if (Objects.equals("clearBatch", methodName)) {
                pendingChunkSizes.clear();
                return null;
            }
            if (Objects.equals("executeUpdate", methodName)) {
                validateParameterCount();
                int updateCount = dataSource.executeUpdate(parameters.size());
                parameters.clear();
                return updateCount;
            }
            return defaultValue(method.getReturnType());
        }

        /** 校验当前分片全部位置参数已经绑定。 */
        private void validateParameterCount() throws SQLException {
            if (parameters.size() != parameterCount) {
                throw new SQLException("测试 PreparedStatement 参数数量不一致");
            }
        }
    }

    /**
     * 获取代理方法的基础类型默认值。
     *
     * @param returnType 方法返回类型
     * @return 默认值
     */
    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) {
            return null;
        }
        if (boolean.class.equals(returnType)) {
            return false;
        }
        if (int.class.equals(returnType)) {
            return 0;
        }
        if (long.class.equals(returnType)) {
            return 0L;
        }
        if (double.class.equals(returnType)) {
            return 0D;
        }
        if (float.class.equals(returnType)) {
            return 0F;
        }
        if (short.class.equals(returnType)) {
            return (short) 0;
        }
        if (byte.class.equals(returnType)) {
            return (byte) 0;
        }
        if (char.class.equals(returnType)) {
            return (char) 0;
        }
        return null;
    }
}
