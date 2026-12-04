package io.kkcoca.transfer.control.dao;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 数据转储批次控制 DAO 测试。
 *
 * @author by AI.Coding
 * @date 2026-05-09
 */
public class BatchControlDaoTest {

    /**
     * FAILED 批次 retryCount 为空时应按 0 参与候选查询。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listClaimCandidatesShouldTreatNullRetryCountAsZero() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "FAILED", null, "SYNC");

        List<BatchControl> candidates = dao.listClaimCandidates(100L,
                new Timestamp(System.currentTimeMillis()), 3, 10);

        Assert.assertEquals(1, candidates.size());
        Assert.assertEquals(Long.valueOf(1L), candidates.get(0).getId());
    }

    /**
     * 已达到重试上限的超时 RUNNING 批次仍应进入候选，先收敛为最终 FAILED。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listClaimCandidatesShouldIncludeTimedOutRunningBatchAtRetryLimit() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertRunningBatch(dataSource, 1L, 3, new Timestamp(1000L));

        List<BatchControl> candidates = dao.listClaimCandidates(
                100L, new Timestamp(60000L), 3, 10);

        Assert.assertEquals(1, candidates.size());
        Assert.assertEquals(Long.valueOf(1L), candidates.get(0).getId());
        Assert.assertEquals(Integer.valueOf(3), candidates.get(0).getRetryCount());
    }

    /**
     * FAILED 批次 retryCount 为空时恢复 READY 应递增为 1。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void retryFailedBatchToReadyShouldTreatNullRetryCountAsZero() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "FAILED", null, "SYNC");

        boolean updated = dao.retryFailedBatchToReady(1L, 3);
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertTrue(updated);
        Assert.assertEquals("READY", batches.get(0).getStatus());
        Assert.assertEquals(Integer.valueOf(1), batches.get(0).getRetryCount());
    }

    /**
     * 阶段失败批次恢复领取时应保留断点状态并清理失败审计字段。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void claimFailedBatchForRetryShouldResumeStatusAndClearFailureAudit() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "FAILED", 0, "CLEAN");
        dao.updateStatus(1L, "FAILED", "FAILED", "CLEAN", "清理死锁");
        Timestamp claimTime = new Timestamp(1234000L);

        boolean updated = dao.claimFailedBatchForRetry(1L, "CLEAN", "VERIFY_DONE", "worker-1", claimTime, 3);
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertTrue(updated);
        Assert.assertEquals("VERIFY_DONE", batches.get(0).getStatus());
        Assert.assertEquals("worker-1", batches.get(0).getWorkerId());
        Assert.assertEquals(claimTime, batches.get(0).getClaimTime());
        Assert.assertEquals(Integer.valueOf(1), batches.get(0).getRetryCount());
        Assert.assertNull(batches.get(0).getFailStage());
        Assert.assertNull(batches.get(0).getFailReason());
    }
    /**
     * 按状态查询批次应返回失败原因等审计字段。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listByTaskIdAndStatusShouldReturnAuditFields() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "READY", 0, null);
        insertBatch(dataSource, 2L, "RUNNING", 0, null);
        insertBatch(dataSource, 3L, "FAILED", 2, "SYNC");
        insertBatch(dataSource, 4L, "DONE", 0, null);
        dao.updateStatus(3L, "FAILED", "FAILED", "SYNC", "同步失败");

        List<BatchControl> readyBatches = dao.listByTaskIdAndStatus(100L, "READY");
        List<BatchControl> runningBatches = dao.listByTaskIdAndStatus(100L, "RUNNING");
        List<BatchControl> failedBatches = dao.listByTaskIdAndStatus(100L, "FAILED");
        List<BatchControl> doneBatches = dao.listByTaskIdAndStatus(100L, "DONE");

        Assert.assertEquals(1, readyBatches.size());
        Assert.assertEquals(1, runningBatches.size());
        Assert.assertEquals(1, failedBatches.size());
        Assert.assertEquals(1, doneBatches.size());
        Assert.assertEquals("SYNC", failedBatches.get(0).getFailStage());
        Assert.assertEquals("同步失败", failedBatches.get(0).getFailReason());
    }

    /**
     * FAILED 批次状态更新时应初始化空 retryCount。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void updateStatusShouldInitializeNullRetryCountWhenFailed() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "RUNNING", null, null);

        boolean updated = dao.updateStatus(1L, "RUNNING", "FAILED", "SYNC", "同步失败");
        List<BatchControl> failedBatches = dao.listByTaskIdAndStatus(100L, "FAILED");

        Assert.assertTrue(updated);
        Assert.assertEquals(Integer.valueOf(0), failedBatches.get(0).getRetryCount());
        Assert.assertEquals("SYNC", failedBatches.get(0).getFailStage());
        Assert.assertEquals("同步失败", failedBatches.get(0).getFailReason());
    }

    /**
     * 生产期失败批次不应参与自动领取候选。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listClaimCandidatesShouldFilterNonRetryableFailStage() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "FAILED", 0, "BATCH_CREATE");

        List<BatchControl> candidates = dao.listClaimCandidates(100L,
                new Timestamp(System.currentTimeMillis()), 3, 10);

        Assert.assertTrue(candidates.isEmpty());
    }

    /** Inline Clean 失败批次应进入普通批次领取候选，供 Consumer 从 SYNC_DONE 恢复。 */
    @Test
    public void listClaimCandidatesShouldIncludeInlineCleanFailure() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "FAILED", 0, "INLINE_CLEAN");

        List<BatchControl> candidates = dao.listClaimCandidates(100L,
                new Timestamp(System.currentTimeMillis()), 3, 10);

        Assert.assertEquals(1, candidates.size());
        Assert.assertEquals("INLINE_CLEAN", candidates.get(0).getFailStage());
    }

    /** FAILED/CLEAN 只能进入 Scheduled Clean 候选。 */
    @Test
    public void listClaimCandidatesShouldExcludeCleanFailure() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "FAILED", 0, "CLEAN");
        Timestamp timeoutBefore = new Timestamp(System.currentTimeMillis());

        List<BatchControl> candidates = dao.listClaimCandidates(100L, timeoutBefore, 3, 10);

        Assert.assertTrue(candidates.isEmpty());
    }

    /**
     * TaskEngine阶段断点候选只包含SYNC_DONE与CLEAN_DONE，不包含VERIFY_DONE。
     */
    @Test
    public void listClaimCandidatesShouldRecoverOnlyTaskEngineIntermediateStatuses() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        Timestamp staleTime = Timestamp.valueOf("2000-01-01 00:00:00");
        Timestamp timeoutBefore = new Timestamp(System.currentTimeMillis() - 60L * 60L * 1000L);
        insertBatch(dataSource, 1L, "SYNC_DONE", 0, null);
        insertBatch(dataSource, 2L, "CLEAN_DONE", 0, null);
        insertBatch(dataSource, 3L, "VERIFY_DONE", 0, null);
        insertBatch(dataSource, 4L, "SYNC_DONE", 0, null);
        updateBatchTime(dataSource, 1L, staleTime);
        updateBatchTime(dataSource, 2L, staleTime);
        updateBatchTime(dataSource, 3L, staleTime);

        List<BatchControl> candidates = dao.listClaimCandidates(100L, timeoutBefore, 3, 10);

        Assert.assertEquals(2, candidates.size());
        Assert.assertEquals(Long.valueOf(1L), candidates.get(0).getId());
        Assert.assertEquals(Long.valueOf(2L), candidates.get(1).getId());
    }

    /**
     * 重新领取阶段断点时应保持状态不变、刷新 owner，并阻止超时边界内的重复领取。
     */
    @Test
    public void claimResumableBatchShouldRefreshOwnerWithoutChangingStatus() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "SYNC_DONE", 0, null);
        updateBatchTime(dataSource, 1L, Timestamp.valueOf("2000-01-01 00:00:00"));
        Timestamp timeoutBefore = new Timestamp(System.currentTimeMillis() - 60L * 60L * 1000L);
        Timestamp claimTime = new Timestamp(1234000L);

        boolean claimed = dao.claimResumableBatch(
                1L, "SYNC_DONE", "restart-worker", claimTime, timeoutBefore);
        boolean duplicateClaimed = dao.claimResumableBatch(
                1L, "SYNC_DONE", "other-worker", claimTime, timeoutBefore);
        BatchControl batch = dao.get(1L);

        Assert.assertTrue(claimed);
        Assert.assertFalse(duplicateClaimed);
        Assert.assertEquals("SYNC_DONE", batch.getStatus());
        Assert.assertEquals("restart-worker", batch.getWorkerId());
        Assert.assertEquals(claimTime, batch.getClaimTime());
    }

    /**
     * 生产期失败批次不应被直接恢复 READY。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void retryFailedBatchToReadyShouldRejectNonRetryableFailStage() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "FAILED", 0, "BATCH_CREATE");

        boolean updated = dao.retryFailedBatchToReady(1L, 3);
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertFalse(updated);
        Assert.assertEquals("FAILED", batches.get(0).getStatus());
        Assert.assertEquals(Integer.valueOf(0), batches.get(0).getRetryCount());
        Assert.assertEquals("BATCH_CREATE", batches.get(0).getFailStage());
    }

    /**
     * 超时 RUNNING 批次应先标记 FAILED，不应原地改写 worker 继续 RUNNING。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void markTimedOutRunningBatchFailedShouldRecordFailedAuditWithoutReclaimingWorker() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        Timestamp oldClaimTime = new Timestamp(1000L);
        insertRunningBatch(dataSource, 1L, 3, oldClaimTime, "worker-old");

        boolean wrongOwnerBlocked = dao.markTimedOutRunningBatchFailed(
                1L, "worker-new", oldClaimTime, new Timestamp(60000L));
        boolean wrongClaimBlocked = dao.markTimedOutRunningBatchFailed(
                1L, "worker-old", new Timestamp(2000L), new Timestamp(60000L));
        boolean updated = dao.markTimedOutRunningBatchFailed(
                1L, "worker-old", oldClaimTime, new Timestamp(60000L));
        boolean blocked = dao.markTimedOutRunningBatchFailed(
                1L, "worker-old", oldClaimTime, new Timestamp(170000L));
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertFalse(wrongOwnerBlocked);
        Assert.assertFalse(wrongClaimBlocked);
        Assert.assertTrue(updated);
        Assert.assertFalse(blocked);
        Assert.assertEquals("FAILED", batches.get(0).getStatus());
        Assert.assertEquals("STATUS_UPDATE", batches.get(0).getFailStage());
        Assert.assertTrue(batches.get(0).getFailReason().contains("RUNNING批次超时"));
        Assert.assertEquals("worker-old", batches.get(0).getWorkerId());
        Assert.assertEquals(Integer.valueOf(3), batches.get(0).getRetryCount());
    }

    /**
     * 旧 worker 的领取信息不匹配时不允许推进批次状态。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void updateStatusByOwnerShouldRejectMismatchedWorkerOwnership() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertRunningBatch(dataSource, 1L, 0, new Timestamp(1000L), "worker-new");

        boolean oldWorkerUpdated = dao.updateStatusByOwner(1L, "worker-old", new Timestamp(1000L), "RUNNING", "SYNC_DONE", null, null);
        boolean newWorkerUpdated = dao.updateStatusByOwner(1L, "worker-new", new Timestamp(1000L), "RUNNING", "SYNC_DONE", null, null);
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertFalse(oldWorkerUpdated);
        Assert.assertTrue(newWorkerUpdated);
        Assert.assertEquals("SYNC_DONE", batches.get(0).getStatus());
    }

    /**
     * DONE 批次不应参与超时恢复或重试。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void doneBatchShouldNotBeRetriedOrMarkedTimedOut() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "DONE", 0, null);

        boolean marked = dao.markTimedOutRunningBatchFailed(
                1L, "worker-old", new Timestamp(1000L), new Timestamp(System.currentTimeMillis()));
        boolean retried = dao.retryFailedBatchToReady(1L, 3);
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertFalse(marked);
        Assert.assertFalse(retried);
        Assert.assertEquals("DONE", batches.get(0).getStatus());
    }

    /**
     * TaskEngine 可执行候选不应包含 RUNNING 批次，但应包含 STATUS_UPDATE 失败的可重试批次。
     * <p>
     * P0-003: STATUS_UPDATE 已纳入可重试失败阶段集合。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listExecutableClaimCandidatesShouldExcludeRunningBatch() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "READY", 0, null);
        insertBatch(dataSource, 2L, "FAILED", 0, "SYNC");
        insertBatch(dataSource, 4L, "FAILED", 0, "STATUS_UPDATE");
        insertBatch(dataSource, 5L, "FAILED", 0, "INLINE_CLEAN");
        insertRunningBatch(dataSource, 3L, 0, new Timestamp(1000L));

        List<BatchControl> candidates = dao.listExecutableClaimCandidates(100L, 3, 10);

        // READY + 三类可恢复失败 = 4 个可执行候选，RUNNING 不参与。
        Assert.assertEquals(4, candidates.size());
        Assert.assertEquals(Long.valueOf(1L), candidates.get(0).getId());
        Assert.assertEquals(Long.valueOf(2L), candidates.get(1).getId());
        Assert.assertEquals(Long.valueOf(4L), candidates.get(2).getId());
        Assert.assertEquals(Long.valueOf(5L), candidates.get(3).getId());
    }

    /**
     * 未超时 RUNNING 批次仍应视为活跃批次。
     * <p>
     * 数据源刷新前不能复用可执行候选查询，否则刚领取且仍在消费的批次会被漏判。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void hasActiveBatchesShouldDetectNotTimedOutRunningBatch() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, "READY", 0, null);
        insertBatch(dataSource, 2L, "DONE", 0, null);
        insertBatch(dataSource, 3L, "FAILED", 0, "BATCH_CREATE");

        Assert.assertFalse(dao.hasActiveBatches());

        insertRunningBatch(dataSource, 4L, 0, new Timestamp(System.currentTimeMillis()), "worker-active");

        Assert.assertTrue(dao.hasActiveBatches());
    }

    /**
     * 消费链路中的阶段完成批次应视为活跃批次。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void hasActiveBatchesShouldDetectIntermediateDoneStatuses() throws Exception {
        assertActiveBatchStatus("SYNC_DONE");
        assertActiveBatchStatus("VERIFY_DONE");
        assertActiveBatchStatus("CLEAN_DONE");
    }

    /**
     * Clean 调度只应查询已超时的 CLEANING 批次，不应误恢复新鲜 owner。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listTimedOutCleaningBatchesShouldOnlyReturnExpiredCleaningBatches() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertCleaningBatch(dataSource, 1L, 0, new Timestamp(1000L));
        insertCleaningBatch(dataSource, 2L, 0, new Timestamp(90000L));
        insertCleaningBatch(dataSource, 3L, 3, new Timestamp(1000L));
        insertBatch(dataSource, 4L, "VERIFY_DONE", 0, null);

        List<BatchControl> batches = dao.listTimedOutCleaningBatches(new Timestamp(60000L), 10);

        Assert.assertEquals(2, batches.size());
        Assert.assertEquals(Long.valueOf(1L), batches.get(0).getId());
        Assert.assertEquals(Long.valueOf(3L), batches.get(1).getId());
        Assert.assertEquals(Integer.valueOf(3), batches.get(1).getRetryCount());
    }

    /**
     * Clean 分段提交心跳应刷新活动时间，并拒绝旧 owner 更新。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void touchCleaningHeartbeatShouldProtectProgressingOwnerFromTimeout() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        Timestamp claimTime = new Timestamp(1000L);
        insertCleaningBatch(dataSource, 1L, 0, claimTime);

        Assert.assertEquals(1, dao.listTimedOutCleaningBatches(
                new Timestamp(System.currentTimeMillis() - 60000L), 10).size());
        Assert.assertFalse(dao.touchBatchHeartbeatByOwner(1L, "old-worker", claimTime, "CLEANING"));
        Assert.assertTrue(dao.touchBatchHeartbeatByOwner(1L, "clean-worker", claimTime, "CLEANING"));
        Assert.assertTrue(dao.listTimedOutCleaningBatches(
                new Timestamp(System.currentTimeMillis() - 60000L), 10).isEmpty());
        Assert.assertFalse(dao.markTimedOutCleaningBatchFailed(1L,
                new Timestamp(System.currentTimeMillis() - 60000L)));
    }

    /**
     * MySQL useAffectedRows=true 下同秒心跳 update=0 时，应通过 owner 查询识别为有效心跳。
     *
     * @throws Exception 注入测试 JDBC 模板失败
     */
    @Test
    public void touchCleaningHeartbeatShouldAcceptNoOpUpdateWhenOwnerStillMatches() throws Exception {
        BatchControlDao dao = new BatchControlDao();
        NamedParameterJdbcTemplate jdbcTemplate = org.mockito.Mockito.mock(NamedParameterJdbcTemplate.class);
        org.mockito.Mockito.when(jdbcTemplate.update(org.mockito.Mockito.anyString(),
                org.mockito.Mockito.any(MapSqlParameterSource.class))).thenReturn(0);
        org.mockito.Mockito.when(jdbcTemplate.queryForObject(org.mockito.Mockito.anyString(),
                org.mockito.Mockito.any(MapSqlParameterSource.class), org.mockito.Mockito.eq(Integer.class)))
                .thenReturn(Integer.valueOf(1), Integer.valueOf(0));
        Field jdbcTemplateField = BatchControlDao.class.getDeclaredField("jdbcTemplate");
        jdbcTemplateField.setAccessible(true);
        jdbcTemplateField.set(dao, jdbcTemplate);

        Timestamp claimTime = new Timestamp(1000L);
        Assert.assertTrue(dao.touchBatchHeartbeatByOwner(1L, "clean-worker", claimTime, "CLEANING"));
        Assert.assertFalse(dao.touchBatchHeartbeatByOwner(1L, "old-worker", claimTime, "CLEANING"));
    }

    /**
     * 超时 CLEANING 批次应标记为 FAILED/CLEAN，等待后续 Clean 重试路径领取。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void markTimedOutCleaningBatchFailedShouldRecordCleanFailureWithoutRetryIncrement() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertCleaningBatch(dataSource, 1L, 3, new Timestamp(1000L));

        boolean updated = dao.markTimedOutCleaningBatchFailed(1L, new Timestamp(60000L));
        boolean blocked = dao.markTimedOutCleaningBatchFailed(1L, new Timestamp(120000L));
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertTrue(updated);
        Assert.assertFalse(blocked);
        Assert.assertEquals("FAILED", batches.get(0).getStatus());
        Assert.assertEquals("CLEAN", batches.get(0).getFailStage());
        Assert.assertTrue(batches.get(0).getFailReason().contains("CLEANING批次超时"));
        Assert.assertEquals(Integer.valueOf(3), batches.get(0).getRetryCount());
    }

    /**
     * 未超时 CLEANING 批次不应被失败恢复，避免覆盖仍在执行的 Clean owner。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void markTimedOutCleaningBatchFailedShouldRejectFreshCleaningBatch() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertCleaningBatch(dataSource, 1L, 0, new Timestamp(90000L));

        boolean updated = dao.markTimedOutCleaningBatchFailed(1L, new Timestamp(60000L));
        List<BatchControl> batches = dao.listByTaskId(100L);

        Assert.assertFalse(updated);
        Assert.assertEquals("CLEANING", batches.get(0).getStatus());
        Assert.assertNull(batches.get(0).getFailStage());
    }

    /**
     * Clean 动态调度应先查询任务，再按任务和批次号读取可清理批次。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void listCleanableBatchesShouldScopeCandidatesByTask() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatchForTask(dataSource, 1L, 100L, 2, "VERIFY_DONE", 0, null);
        insertBatchForTask(dataSource, 2L, 200L, 2, "VERIFY_DONE", 0, null);
        insertBatchForTask(dataSource, 3L, 200L, 1, "FAILED", 2, "CLEAN");
        insertBatchForTask(dataSource, 4L, 300L, 1, "FAILED", 3, "CLEAN");
        insertBatchForTask(dataSource, 5L, 400L, 1, "FAILED", 0, "SYNC");
        insertBatchForTask(dataSource, 6L, 500L, 1, "CLEANING", 0, null);

        List<Long> taskIds = dao.listCleanableTaskIds(3, 10);
        List<BatchControl> taskBatches = dao.listCleanableBatches(200L, 3, 10);

        Assert.assertEquals(3, taskIds.size());
        Assert.assertEquals(Long.valueOf(100L), taskIds.get(0));
        Assert.assertEquals(Long.valueOf(200L), taskIds.get(1));
        Assert.assertEquals(Long.valueOf(500L), taskIds.get(2));
        Assert.assertEquals(2, taskBatches.size());
        Assert.assertEquals(Long.valueOf(3L), taskBatches.get(0).getId());
        Assert.assertEquals(Long.valueOf(2L), taskBatches.get(1).getId());
    }

    /**
     * 阶段二过渡期应按原 owner CAS 接管 BatchExecutor 保留的 CLEANING 批次。
     *
     * @throws Exception 测试数据库异常
     */
    @Test
    public void claimCleaningBatchForHandoffShouldReplaceExactOwner() throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        Timestamp currentClaimTime = new Timestamp(1000L);
        Timestamp newClaimTime = new Timestamp(2000L);
        insertCleaningBatch(dataSource, 1L, 0, currentClaimTime);

        boolean rejected = dao.claimCleaningBatchForHandoff(1L, "wrong-worker",
                currentClaimTime, "clean-new", newClaimTime);
        boolean claimed = dao.claimCleaningBatchForHandoff(1L, "clean-worker",
                currentClaimTime, "clean-new", newClaimTime);
        BatchControl batch = dao.listByTaskId(100L).get(0);

        Assert.assertFalse(rejected);
        Assert.assertTrue(claimed);
        Assert.assertEquals(BatchStatus.CLEANING.name(), batch.getStatus());
        Assert.assertEquals("clean-new", batch.getWorkerId());
        Assert.assertEquals(newClaimTime, batch.getClaimTime());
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
     * 创建批次控制 DAO。
     *
     * @param dataSource 测试数据源
     * @return 批次控制 DAO
     */
    private BatchControlDao createDao(DataSource dataSource) {
        BatchControlDao dao = new BatchControlDao();
        dao.setDataSource(dataSource);
        return dao;
    }

    /**
     * 断言指定批次状态会阻止运行期数据源刷新。
     *
     * @param status 批次状态
     * @throws Exception 测试数据库异常
     */
    private void assertActiveBatchStatus(String status) throws Exception {
        DataSource dataSource = createDataSource();
        BatchControlDao dao = createDao(dataSource);
        createBatchTable(dataSource);
        insertBatch(dataSource, 1L, status, 0, null);

        Assert.assertTrue(dao.hasActiveBatches());
    }

    /**
     * 创建批次控制测试表。
     *
     * @param dataSource 测试数据源
     * @throws Exception 测试数据库异常
     */
    private void createBatchTable(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("create table DT_TRANSFER_BATCH(ID integer primary key,TASK_ID integer,BATCH_NO integer,MODULE varchar(64),ROOT_TABLE varchar(64),ROOT_OBJECT_TYPE varchar(64),ROOT_IDS varchar(255),BATCH_SIZE integer,STATUS varchar(32),RETRY_COUNT integer,WORKER_ID varchar(64),CLAIM_TIME timestamp,FAIL_STAGE varchar(32),FAIL_REASON varchar(255),START_TIME timestamp,END_TIME timestamp,CREATE_TIME timestamp,UPDATE_TIME timestamp)");
        }
    }

    /**
     * 插入批次控制测试数据。
     *
     * @param dataSource 测试数据源
     * @param id 批次 ID
     * @param status 批次状态
     * @param retryCount 重试次数
     * @throws Exception 测试数据库异常
     */
    private void insertBatch(DataSource dataSource, Long id, String status, Integer retryCount, String failStage) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            String retryValue = Objects.isNull(retryCount) ? "null" : String.valueOf(retryCount);
            String failStageValue = Objects.isNull(failStage) ? "null" : "'" + failStage + "'";
            statement.execute("insert into DT_TRANSFER_BATCH(ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,FAIL_STAGE,CREATE_TIME,UPDATE_TIME) values("
                    + id + ",100,1,'orders','ORDER_HEADER','OrderHeader','1',500,'" + status + "'," + retryValue + "," + failStageValue + ",CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        }
    }

    /** 设置批次更新时间，用于精确验证阶段断点超时边界。 */
    private void updateBatchTime(DataSource dataSource, Long id, Timestamp updateTime) throws Exception {
        try (Connection connection = dataSource.getConnection();
                java.sql.PreparedStatement statement = connection.prepareStatement(
                        "update DT_TRANSFER_BATCH set UPDATE_TIME=? where ID=?")) {
            statement.setTimestamp(1, updateTime);
            statement.setLong(2, id);
            statement.executeUpdate();
        }
    }

    /**
     * 插入指定任务和批次号的批次控制测试数据。
     *
     * @param dataSource 测试数据源
     * @param id 批次 ID
     * @param taskId 任务 ID
     * @param batchNo 批次号
     * @param status 批次状态
     * @param retryCount 重试次数
     * @param failStage 失败阶段
     * @throws Exception 测试数据库异常
     */
    private void insertBatchForTask(DataSource dataSource, Long id, Long taskId, int batchNo, String status,
            Integer retryCount, String failStage) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            String retryValue = Objects.isNull(retryCount) ? "null" : String.valueOf(retryCount);
            String failStageValue = Objects.isNull(failStage) ? "null" : "'" + failStage + "'";
            statement.execute("insert into DT_TRANSFER_BATCH(ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,FAIL_STAGE,CREATE_TIME,UPDATE_TIME) values("
                    + id + "," + taskId + "," + batchNo + ",'orders','ORDER_HEADER','OrderHeader','1',500,'"
                    + status + "'," + retryValue + "," + failStageValue + ",CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        }
    }

    /**
     * 插入 CLEANING 批次控制测试数据。
     *
     * @param dataSource 测试数据源
     * @param id 批次 ID
     * @param retryCount 重试次数
     * @param claimTime 领取时间
     * @throws Exception 测试数据库异常
     */
    private void insertCleaningBatch(DataSource dataSource, Long id, Integer retryCount, Timestamp claimTime) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("insert into DT_TRANSFER_BATCH(ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,CREATE_TIME,UPDATE_TIME) values("
                    + id + ",100," + id + ",'orders','ORDER_HEADER','OrderHeader','1',500,'CLEANING'," + retryCount + ",'clean-worker'," + claimTime.getTime() + ",CURRENT_TIMESTAMP," + claimTime.getTime() + ")");
        }
    }

    /**
     * 插入 RUNNING 批次控制测试数据。
     *
     * @param dataSource 测试数据源
     * @param id 批次 ID
     * @param retryCount 重试次数
     * @param claimTime 领取时间
     * @throws Exception 测试数据库异常
     */
    private void insertRunningBatch(DataSource dataSource, Long id, Integer retryCount, Timestamp claimTime) throws Exception {
        insertRunningBatch(dataSource, id, retryCount, claimTime, null);
    }

    /**
     * 插入 RUNNING 批次控制测试数据。
     *
     * @param dataSource 测试数据源
     * @param id 批次 ID
     * @param retryCount 重试次数
     * @param claimTime 领取时间
     * @param workerId 执行节点标识
     * @throws Exception 测试数据库异常
     */
    private void insertRunningBatch(DataSource dataSource, Long id, Integer retryCount, Timestamp claimTime, String workerId) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            String workerValue = Objects.isNull(workerId) ? "null" : "'" + workerId + "'";
            statement.execute("insert into DT_TRANSFER_BATCH(ID,TASK_ID,BATCH_NO,MODULE,ROOT_TABLE,ROOT_OBJECT_TYPE,ROOT_IDS,BATCH_SIZE,STATUS,RETRY_COUNT,WORKER_ID,CLAIM_TIME,CREATE_TIME,UPDATE_TIME) values("
                    + id + ",100,1,'orders','ORDER_HEADER','OrderHeader','1',500,'RUNNING'," + retryCount + "," + workerValue + "," + claimTime.getTime() + ",CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        }
    }
}
