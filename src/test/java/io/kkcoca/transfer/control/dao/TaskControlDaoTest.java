package io.kkcoca.transfer.control.dao;

import io.kkcoca.transfer.control.entity.TaskControl;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

/**
 * 数据转储任务控制 DAO 测试。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class TaskControlDaoTest {

    /**
     * 查询可执行任务时应按限制数量返回。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listExecutableTasksShouldRespectLimit() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "READY");
        insertTask(dataSource, 2L, "READY");

        List<TaskControl> tasks = dao.listExecutableTasks(3, 1);

        Assert.assertEquals(1, tasks.size());
        Assert.assertEquals(Long.valueOf(1L), tasks.get(0).getId());
    }

    /**
     * RUNNING 任务存在可执行批次时应参与查询。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listExecutableTasksShouldIncludeRunningTaskWithExecutableBatch() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "RUNNING");
        insertBatch(dataSource, 10L, 1L, "READY", 0, null);

        List<TaskControl> tasks = dao.listExecutableTasks(3, 10);

        Assert.assertEquals(1, tasks.size());
        Assert.assertEquals(Long.valueOf(1L), tasks.get(0).getId());
    }

    /** RUNNING 任务存在 Inline Clean 可恢复失败批次时应参与查询。 */
    @Test
    public void listExecutableTasksShouldIncludeInlineCleanFailure() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "RUNNING");
        insertBatch(dataSource, 10L, 1L, "FAILED", 0, "INLINE_CLEAN");

        List<TaskControl> tasks = dao.listExecutableTasks(3, 10);

        Assert.assertEquals(1, tasks.size());
        Assert.assertEquals(Long.valueOf(1L), tasks.get(0).getId());
    }

    /** FAILED/CLEAN 任务不进入 TaskEngine 候选。 */
    @Test
    public void listExecutableTasksShouldExcludeCleanFailure() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "RUNNING");
        insertBatch(dataSource, 10L, 1L, "FAILED", 0, "CLEAN");
        Timestamp timeoutBefore = new Timestamp(System.currentTimeMillis());

        List<TaskControl> tasks = dao.listExecutableTasks(timeoutBefore, 3, 10);

        Assert.assertTrue(tasks.isEmpty());
    }

    /**
     * RUNNING 任务仅存在超时 RUNNING 批次时应参与查询。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listExecutableTasksShouldIncludeRunningTaskWithTimedOutRunningBatch() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "RUNNING");
        Timestamp runningTimeoutBefore = new Timestamp(System.currentTimeMillis() - 60L * 60L * 1000L);
        // 超时扫描不能被重试上限过滤，否则达到上限的失联批次会永久阻塞 Task 汇总。
        insertBatch(dataSource, 10L, 1L, "RUNNING", 3, null, Timestamp.valueOf("2000-01-01 00:00:00"));

        List<TaskControl> tasks = dao.listExecutableTasks(runningTimeoutBefore, 3, 10);

        Assert.assertEquals(1, tasks.size());
        Assert.assertEquals(Long.valueOf(1L), tasks.get(0).getId());
    }

    /**
     * RUNNING 任务全部批次已终态时应重新参与查询，以恢复崩溃窗口丢失的任务汇总。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listExecutableTasksShouldIncludeRunningTaskWithOnlyTerminalBatches() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "RUNNING");
        insertBatch(dataSource, 10L, 1L, "DONE", 0, null);

        List<TaskControl> tasks = dao.listExecutableTasks(3, 10);

        Assert.assertEquals(1, tasks.size());
        Assert.assertEquals(Long.valueOf(1L), tasks.get(0).getId());
    }

    /**
     * 仍等待异步 Clean 的 RUNNING 任务不应被终态恢复查询提前领取。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listExecutableTasksShouldExcludeRunningTaskWithPendingCleanBatch() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "RUNNING");
        insertBatch(dataSource, 10L, 1L, "VERIFY_DONE", 0, null);

        List<TaskControl> tasks = dao.listExecutableTasks(3, 10);

        Assert.assertTrue(tasks.isEmpty());
    }

    /**
     * 重启恢复查询应发现超时的 SYNC_DONE/CLEAN_DONE，并按 Clean 模式隔离 VERIFY_DONE。
     */
    @Test
    public void listExecutableTasksShouldRecoverStaleIntermediateStatusesByCleanMode() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        Timestamp staleTime = Timestamp.valueOf("2000-01-01 00:00:00");
        Timestamp timeoutBefore = new Timestamp(System.currentTimeMillis() - 60L * 60L * 1000L);
        for (long taskId = 1L; taskId <= 4L; taskId++) {
            insertTask(dataSource, taskId, "RUNNING");
        }
        insertBatch(dataSource, 11L, 1L, "SYNC_DONE", 0, null);
        insertBatch(dataSource, 12L, 2L, "CLEAN_DONE", 0, null);
        insertBatch(dataSource, 13L, 3L, "VERIFY_DONE", 0, null);
        insertBatch(dataSource, 14L, 4L, "SYNC_DONE", 0, null);
        updateBatchTime(dataSource, 11L, staleTime);
        updateBatchTime(dataSource, 12L, staleTime);
        updateBatchTime(dataSource, 13L, staleTime);

        List<TaskControl> tasks = dao.listExecutableTasks(timeoutBefore, 3, 10);

        Assert.assertEquals(2, tasks.size());
        Assert.assertEquals(Long.valueOf(1L), tasks.get(0).getId());
        Assert.assertEquals(Long.valueOf(2L), tasks.get(1).getId());
    }

    /**
     * 任务批次数绝对对账应覆盖旧值，并允许可重试失败恢复为零。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void updateBatchCountsShouldReplaceExistingCounts() throws Exception {
        DataSource dataSource = createDataSource();
        TaskControlDao dao = createDao(dataSource);
        createTables(dataSource);
        insertTask(dataSource, 1L, "RUNNING");

        Assert.assertTrue(dao.updateBatchCounts(1L, 0, 0, 1, 1));
        TaskControl failed = dao.get(1L);
        Assert.assertEquals(Integer.valueOf(1), failed.getSuccessBatchCount());
        Assert.assertEquals(Integer.valueOf(1), failed.getFailedBatchCount());

        // 旧快照不能在新值写入后把计数覆盖回零。
        Assert.assertFalse(dao.updateBatchCounts(1L, 0, 0, 0, 0));
        TaskControl afterStaleUpdate = dao.get(1L);
        Assert.assertEquals(Integer.valueOf(1), afterStaleUpdate.getSuccessBatchCount());
        Assert.assertEquals(Integer.valueOf(1), afterStaleUpdate.getFailedBatchCount());

        Assert.assertTrue(dao.updateBatchCounts(1L, 1, 1, 1, 0));
        TaskControl recovered = dao.get(1L);
        Assert.assertEquals(Integer.valueOf(1), recovered.getSuccessBatchCount());
        Assert.assertEquals(Integer.valueOf(0), recovered.getFailedBatchCount());
    }

    /**
     * 创建测试数据源。
     *
     * @return 测试数据源
     */
    private DataSource createDataSource() {
        return new DriverManagerDataSource("jdbc:sqlite:target/" + UUID.randomUUID().toString() + ".db");
    }

    /**
     * 创建任务控制 DAO。
     *
     * @param dataSource 测试数据源
     * @return 任务控制 DAO
     */
    private TaskControlDao createDao(DataSource dataSource) {
        TaskControlDao dao = new TaskControlDao();
        dao.setDataSource(dataSource);
        return dao;
    }

    /**
     * 创建测试表。
     *
     * @param dataSource 测试数据源
     * @throws Exception 测试数据库异常
     */
    private void createTables(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("create table DT_TRANSFER_TASK(ID integer primary key,TASK_NAME varchar(128),MODULE varchar(64),ROOT_TABLE varchar(64),ROOT_OBJECT_TYPE varchar(64),FILTER_CONDITION varchar(255),TOTAL_BATCH_COUNT integer,SUCCESS_BATCH_COUNT integer,FAILED_BATCH_COUNT integer,STATUS varchar(32),FAIL_REASON varchar(255),START_TIME timestamp,END_TIME timestamp,CREATE_TIME timestamp,UPDATE_TIME timestamp)");
            statement.execute("create table DT_TRANSFER_BATCH(ID integer primary key,TASK_ID integer,BATCH_NO integer,MODULE varchar(64),ROOT_TABLE varchar(64),ROOT_OBJECT_TYPE varchar(64),ROOT_IDS varchar(255),BATCH_SIZE integer,STATUS varchar(32),RETRY_COUNT integer,WORKER_ID varchar(64),CLAIM_TIME timestamp,FAIL_STAGE varchar(32),FAIL_REASON varchar(255),START_TIME timestamp,END_TIME timestamp,CREATE_TIME timestamp,UPDATE_TIME timestamp)");
        }
    }

    /**
     * 插入任务控制测试数据。
     *
     * @param dataSource 测试数据源
     * @param id 任务 ID
     * @param status 任务状态
     * @throws Exception 测试数据库异常
     */
    private void insertTask(DataSource dataSource, Long id, String status) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("insert into DT_TRANSFER_TASK(ID,TASK_NAME,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,TOTAL_BATCH_COUNT,SUCCESS_BATCH_COUNT,FAILED_BATCH_COUNT,STATUS,CREATE_TIME,UPDATE_TIME) values("
                    + id + ",'task','orders','ORDER_HEADER','OrderHeader',1,0,0,'" + status + "',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        }
    }

    /**
     * 插入批次控制测试数据。
     *
     * @param dataSource 测试数据源
     * @param id 批次 ID
     * @param taskId 任务 ID
     * @param status 批次状态
     * @param retryCount 重试次数
     * @param failStage 失败阶段
     * @throws Exception 测试数据库异常
     */
    private void insertBatch(DataSource dataSource, Long id, Long taskId, String status, Integer retryCount,
            String failStage) throws Exception {
        insertBatch(dataSource, id, taskId, status, retryCount, failStage, null);
    }

    /**
     * 插入批次控制测试数据（含领取时间）。
     * <p>
     * 使用 PreparedStatement 确保 Timestamp 参数与 JDBC 查询绑定格式一致，
     * 避免 SQLite 字面量格式与 setTimestamp 不匹配导致比较失败。
     *
     * @param dataSource 测试数据源
     * @param id 批次 ID
     * @param taskId 任务 ID
     * @param status 批次状态
     * @param retryCount 重试次数
     * @param failStage 失败阶段
     * @param claimTime 领取时间
     * @throws Exception 测试数据库异常
     */
    private void insertBatch(DataSource dataSource, Long id, Long taskId, String status, Integer retryCount,
            String failStage, Timestamp claimTime) throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            // 14 列 = 12 个 ? 占位符 + 2 个 CURRENT_TIMESTAMP 字面值，确保列数与值数严格匹配
            java.sql.PreparedStatement ps = connection.prepareStatement(
                    "insert into DT_TRANSFER_BATCH(ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,CLAIM_TIME,FAIL_STAGE,CREATE_TIME,UPDATE_TIME) values(?,?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
            ps.setLong(1, id);
            ps.setLong(2, taskId);
            ps.setInt(3, 1);
            ps.setString(4, "orders");
            ps.setString(5, "ORDER_HEADER");
            ps.setString(6, "OrderHeader");
            ps.setString(7, "1");
            ps.setInt(8, 500);
            ps.setString(9, status);
            ps.setInt(10, retryCount);
            // 使用 setTimestamp 保证与 DAO 查询的 setTimestamp 格式一致
            if (java.util.Objects.nonNull(claimTime)) {
                ps.setTimestamp(11, claimTime);
            } else {
                ps.setNull(11, java.sql.Types.TIMESTAMP);
            }
            // 失败阶段：null 时用 setNull
            if (java.util.Objects.nonNull(failStage)) {
                ps.setString(12, failStage);
            } else {
                ps.setNull(12, java.sql.Types.VARCHAR);
            }
            ps.executeUpdate();
        }
    }

    /** 设置批次更新时间，用于验证阶段断点只在超时后重新进入任务查询。 */
    private void updateBatchTime(DataSource dataSource, Long id, Timestamp updateTime) throws Exception {
        try (Connection connection = dataSource.getConnection();
                java.sql.PreparedStatement statement = connection.prepareStatement(
                        "update DT_TRANSFER_BATCH set UPDATE_TIME=? where ID=?")) {
            statement.setTimestamp(1, updateTime);
            statement.setLong(2, id);
            statement.executeUpdate();
        }
    }
}
