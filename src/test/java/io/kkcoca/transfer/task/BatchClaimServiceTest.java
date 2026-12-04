package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemSyncStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.service.ControlService;
import org.junit.Assert;
import org.junit.Test;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 批次领取服务独立测试，覆盖领取、重试、超时恢复和边界场景。
 *
 * @author by AI.Coding
 * @date 2026-06-25
 */
public class BatchClaimServiceTest {

    @Test
    public void claimNextBatchesShouldReturnEmptyWhenTaskIdNull() {
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(new StubControlService());

        List<BatchControl> result = claimService.claimNextBatches(null, "w1", 1);

        Assert.assertTrue(result.isEmpty());
    }

    @Test
    public void claimNextBatchesShouldReturnEmptyWhenWorkerIdEmpty() {
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(new StubControlService());

        List<BatchControl> result = claimService.claimNextBatches(1L, "", 1);

        Assert.assertTrue(result.isEmpty());
    }

    @Test
    public void claimNextBatchesShouldReturnEmptyWhenNoCandidates() {
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.<BatchControl>emptyList());
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertTrue(result.isEmpty());
    }

    @Test
    public void claimNextBatchesShouldClaimReadyBatch() {
        BatchControl batch = createBatch(1L, "READY", null, 0);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimReadyResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals("RUNNING", result.get(0).getStatus());
        Assert.assertEquals("w1", result.get(0).getWorkerId());
    }

    @Test
    public void claimNextBatchesShouldRetryFailedBatchWhenRetryable() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.SYNC.name(), 0);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setRetryFailedToReadyResult(true);
        controlService.setClaimReadyResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals("RUNNING", result.get(0).getStatus());
        Assert.assertTrue(controlService.retryFailedCalled);
    }

    @Test
    public void claimNextBatchesShouldNotRetryNonRetryableFailStage() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.BATCH_CREATE.name(), 0);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertTrue(result.isEmpty());
    }

    @Test
    public void claimNextBatchesShouldNotRetryWhenExceededMaxRetryCount() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.SYNC.name(), 3);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        BatchClaimService claimService = new BatchClaimService();
        claimService.setMaxRetryCount(3);
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertTrue(result.isEmpty());
    }

    /** FAILED 的可重试与终态矩阵必须复用领取服务的阶段和次数规则。 */
    @Test
    public void failureClassificationShouldMatchRetryStageAndLimitMatrix() {
        BatchClaimService claimService = new BatchClaimService();
        claimService.setMaxRetryCount(3);

        assertFailureClassification(claimService, FailStage.BATCH_CREATE, 0, false);
        assertFailureClassification(claimService, FailStage.SYNC, 0, true);
        assertFailureClassification(claimService, FailStage.VERIFY, 2, true);
        assertFailureClassification(claimService, FailStage.INLINE_CLEAN, 2, true);
        assertFailureClassification(claimService, FailStage.CLEAN, 2, true);
        assertFailureClassification(claimService, FailStage.STATUS_UPDATE, 2, true);
        assertFailureClassification(claimService, FailStage.SYNC, 3, false);

        BatchControl nullRetryCount = createBatch(8L, BatchStatus.FAILED.name(), FailStage.SYNC.name(), 0);
        nullRetryCount.setRetryCount(null);
        Assert.assertTrue(claimService.isRetryableFailure(nullRetryCount));
        Assert.assertFalse(claimService.isTerminalFailure(nullRetryCount));

        BatchControl running = createBatch(9L, BatchStatus.RUNNING.name(), FailStage.SYNC.name(), 3);
        Assert.assertFalse(claimService.isRetryableFailure(running));
        Assert.assertFalse(claimService.isTerminalFailure(running));
    }

    @Test
    public void claimNextBatchesShouldRecoverTimedOutRunningBatch() {
        BatchControl batch = createBatch(1L, "RUNNING", null, 0);
        Timestamp oldClaimTime = new Timestamp(1000L);
        batch.setWorkerId("worker-old");
        batch.setClaimTime(oldClaimTime);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setMarkTimedOutResult(true);
        controlService.setRetryFailedToReadyResult(true);
        controlService.setClaimReadyResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals("RUNNING", result.get(0).getStatus());
        Assert.assertTrue(controlService.markTimedOutCalled);
        Assert.assertEquals("worker-old", controlService.timedOutWorkerId);
        Assert.assertEquals(oldClaimTime, controlService.timedOutClaimTime);
    }

    /** 达到重试上限的超时 RUNNING 应落为最终 FAILED，但不能再次领取。 */
    @Test
    public void claimNextBatchesShouldFinalizeTimedOutRunningBatchAtRetryLimitWithoutReclaiming() {
        BatchControl batch = createBatch(1L, "RUNNING", null, 3);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setMarkTimedOutResult(true);
        controlService.setRetryFailedToReadyResult(true);
        controlService.setClaimReadyResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);
        claimService.setMaxRetryCount(3);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertTrue(result.isEmpty());
        Assert.assertTrue(controlService.markTimedOutCalled);
        Assert.assertFalse(controlService.retryFailedCalled);
        Assert.assertFalse(controlService.claimFailedForRetryCalled);
    }

    @Test
    public void claimNextBatchesShouldRespectMaxClaimCount() {
        List<BatchControl> candidates = new ArrayList<BatchControl>();
        for (int i = 1; i <= 5; i++) {
            BatchControl batch = createBatch((long) i, "READY", null, 0);
            candidates.add(batch);
        }
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(candidates);
        controlService.setClaimReadyResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 2);

        Assert.assertEquals(2, result.size());
    }

    @Test
    public void claimNextBatchesShouldSpreadEightClaimsAcrossSixtyFourCandidates() {
        StubControlService controlService = readyCandidates(64);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 8);

        Assert.assertEquals(64, controlService.requestedCandidateLimit);
        Assert.assertEquals(Arrays.asList(1L, 9L, 17L, 25L, 33L, 41L, 49L, 57L), batchIds(result));
    }

    @Test
    public void claimNextBatchesShouldSpreadFourClaimsAcrossSixteenCandidates() {
        StubControlService controlService = readyCandidates(16);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 4);

        Assert.assertEquals(16, controlService.requestedCandidateLimit);
        Assert.assertEquals(Arrays.asList(1L, 5L, 9L, 13L), batchIds(result));
    }

    @Test
    public void claimNextBatchesShouldKeepOriginalOrderForSingleClaim() {
        StubControlService controlService = readyCandidates(4);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, controlService.requestedCandidateLimit);
        Assert.assertEquals(Collections.singletonList(1L), batchIds(result));
    }

    @Test
    public void claimNextBatchesShouldUseFallbackCandidatesWhenClaimConflicts() {
        StubControlService controlService = readyCandidates(16);
        controlService.failedReadyBatchIds.addAll(Arrays.asList(1L, 5L));
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 4);

        Assert.assertEquals(Arrays.asList(9L, 13L, 2L, 6L), batchIds(result));
    }

    @Test
    public void claimNextBatchesShouldThrowOnException() {
        StubControlService controlService = new StubControlService();
        controlService.setThrowOnListCandidates(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        try {
            claimService.claimNextBatches(1L, "w1", 1);
            Assert.fail("批次领取异常必须向 TaskEngine 暴露");
        } catch (IllegalStateException e) {
            Assert.assertTrue(e.getMessage().contains("批次领取失败"));
        }
    }

    @Test
    public void claimNextBatchesShouldResumeStatusUpdateVerifyDoneFromSyncDone() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.STATUS_UPDATE.name(), 0);
        batch.setFailReason(StatusUpdateFailure.encode(BatchStatus.VERIFY_DONE, "模拟状态更新失败"));
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimFailedForRetryResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals(BatchStatus.SYNC_DONE.name(), result.get(0).getStatus());
        Assert.assertTrue(controlService.claimFailedForRetryCalled);
        Assert.assertFalse(controlService.retryFailedCalled);
        Assert.assertEquals(BatchStatus.SYNC_DONE, controlService.resumeStatus);
    }

    /** Inline Clean 失败应从 VERIFY_DONE 断点恢复，避免重复执行 Verify。 */
    @Test
    public void claimNextBatchesShouldResumeInlineCleanFromVerifyDone() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.INLINE_CLEAN.name(), 0);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimFailedForRetryResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals(BatchStatus.VERIFY_DONE.name(), result.get(0).getStatus());
        Assert.assertEquals(FailStage.INLINE_CLEAN, controlService.resumeFailStage);
        Assert.assertEquals(BatchStatus.VERIFY_DONE, controlService.resumeStatus);
        Assert.assertFalse(controlService.retryFailedCalled);
    }

    @Test
    public void claimNextBatchesShouldResumeStatusUpdateCleanDoneFromVerifyDone() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.STATUS_UPDATE.name(), 0);
        batch.setFailReason(StatusUpdateFailure.encode(BatchStatus.CLEAN_DONE, "模拟状态更新失败"));
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimFailedForRetryResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals(BatchStatus.CLEANING.name(), result.get(0).getStatus());
        Assert.assertTrue(controlService.claimFailedForRetryCalled);
        Assert.assertFalse(controlService.retryFailedCalled);
        Assert.assertEquals(BatchStatus.CLEANING, controlService.resumeStatus);
    }

    @Test
    public void claimNextBatchesShouldResumeStatusUpdateDoneFromCleanDone() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.STATUS_UPDATE.name(), 0);
        batch.setFailReason(StatusUpdateFailure.encode(BatchStatus.DONE, "模拟状态更新失败"));
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimFailedForRetryResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals(BatchStatus.CLEAN_DONE.name(), result.get(0).getStatus());
        Assert.assertTrue(controlService.claimFailedForRetryCalled);
        Assert.assertFalse(controlService.retryFailedCalled);
        Assert.assertEquals(BatchStatus.CLEAN_DONE, controlService.resumeStatus);
    }

    /** SYNC_DONE 状态更新失败应恢复 RUNNING 并重新执行 Sync。 */
    @Test
    public void claimNextBatchesShouldResumeStatusUpdateSyncDoneFromRunning() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.STATUS_UPDATE.name(), 0);
        batch.setFailReason(StatusUpdateFailure.encode(BatchStatus.SYNC_DONE, "模拟状态更新失败"));
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimFailedForRetryResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals(BatchStatus.RUNNING.name(), result.get(0).getStatus());
        Assert.assertEquals(BatchStatus.RUNNING, controlService.resumeStatus);
    }

    /** STATUS_UPDATE 不得再从中文描述或冒号内容推导恢复断点。 */
    @Test
    public void claimNextBatchesShouldIgnoreLegacyNaturalLanguageStatusTarget() {
        BatchControl batch = createBatch(1L, "FAILED", FailStage.STATUS_UPDATE.name(), 0);
        batch.setFailReason("批次状态推进失败：VERIFY_DONE");
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setRetryFailedToReadyResult(true);
        controlService.setClaimReadyResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals(BatchStatus.RUNNING.name(), result.get(0).getStatus());
        Assert.assertFalse(controlService.claimFailedForRetryCalled);
        Assert.assertTrue(controlService.retryFailedCalled);
    }

    /** 稳定编码应只解析头部目标，不受详情中的状态文本干扰。 */
    @Test
    public void statusUpdateFailureShouldEncodeAndParseStableTarget() {
        String failReason = StatusUpdateFailure.encode(BatchStatus.CLEAN_DONE,
                "详情包含VERIFY_DONE:但不应改变目标");

        Assert.assertEquals("[STATUS_UPDATE:CLEAN_DONE] 详情包含VERIFY_DONE:但不应改变目标", failReason);
        Assert.assertEquals(BatchStatus.CLEAN_DONE, StatusUpdateFailure.parseTarget(failReason));
        Assert.assertEquals(BatchStatus.CLEANING, StatusUpdateFailure.resolveResumeStatus(failReason));
    }

    /** 进程重启后应重新领取超时的 SYNC_DONE 断点，并从 Verify 阶段继续。 */
    @Test
    public void claimNextBatchesShouldResumeStaleSyncDoneBatch() {
        assertResumableBatch(BatchStatus.SYNC_DONE);
    }

    /** 进程重启后应重新领取超时的 CLEAN_DONE 断点，并只完成最终状态推进。 */
    @Test
    public void claimNextBatchesShouldResumeStaleCleanDoneBatch() {
        assertResumableBatch(BatchStatus.CLEAN_DONE);
    }

    /** VERIFY_DONE 只允许 TaskEngine 的 Scheduled Clean 路径领取，Transfer 路径不得抢占。 */
    @Test
    public void claimNextBatchesShouldNotResumeVerifyDone() {
        BatchControl batch = createBatch(1L, BatchStatus.VERIFY_DONE.name(), null, 0);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimResumableResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertTrue(result.isEmpty());
        Assert.assertNull(controlService.claimedResumableStatus);
    }

    /** FAILED/CLEAN 只能由 TaskEngine 的 Scheduled Clean 路径恢复。 */
    @Test
    public void claimNextBatchesShouldNotClaimCleanFailure() {
        BatchControl batch = createBatch(1L, BatchStatus.FAILED.name(), FailStage.CLEAN.name(), 0);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimFailedForRetryResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertTrue(result.isEmpty());
        Assert.assertFalse(controlService.claimFailedForRetryCalled);
    }

    /** Scheduled Clean 应通过控制层原子领取 VERIFY_DONE。 */
    @Test
    public void claimScheduledCleanBatchShouldClaimVerifyDone() {
        BatchControl batch = createBatch(1L, BatchStatus.VERIFY_DONE.name(), null, 0);
        StubControlService controlService = new StubControlService();
        controlService.claimBatchForCleanResult = true;
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        BatchControl claimed = claimService.claimScheduledCleanBatch(batch, "clean-worker");

        Assert.assertNotNull(claimed);
        Assert.assertEquals(BatchStatus.CLEANING.name(), claimed.getStatus());
        Assert.assertEquals("clean-worker", claimed.getWorkerId());
    }

    /** 混合模式 CLEANING 应按原 owner CAS handoff。 */
    @Test
    public void claimScheduledCleanBatchShouldHandoffCleaningOwner() {
        BatchControl batch = createBatch(1L, BatchStatus.CLEANING.name(), null, 0);
        batch.setWorkerId("batch-worker");
        batch.setClaimTime(new Timestamp(1000L));
        StubControlService controlService = new StubControlService();
        controlService.claimCleaningHandoffResult = true;
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        BatchControl claimed = claimService.claimScheduledCleanBatch(batch, "clean-worker");

        Assert.assertNotNull(claimed);
        Assert.assertTrue(controlService.claimCleaningHandoffCalled);
    }

    /** 超时 CLEANING 的最终恢复必须委托控制层 CAS。 */
    @Test
    public void recoverTimedOutScheduledCleanBatchShouldDelegateAtomicRecovery() {
        BatchControl batch = createBatch(1L, BatchStatus.CLEANING.name(), null, 0);
        StubControlService controlService = new StubControlService();
        controlService.markTimedOutCleaningResult = true;
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        Assert.assertTrue(claimService.recoverTimedOutScheduledCleanBatch(batch, new Timestamp(1000L)));
        Assert.assertTrue(controlService.markTimedOutCleaningCalled);
    }

    /** 断言阶段断点能够保持原状态并刷新 owner。 */
    private void assertResumableBatch(BatchStatus status) {
        BatchControl batch = createBatch(1L, status.name(), null, 0);
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(Collections.singletonList(batch));
        controlService.setClaimResumableResult(true);
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);

        List<BatchControl> result = claimService.claimNextBatches(1L, "w1", 1);

        Assert.assertEquals(1, result.size());
        Assert.assertEquals(status.name(), result.get(0).getStatus());
        Assert.assertEquals("w1", result.get(0).getWorkerId());
        Assert.assertEquals(status, controlService.claimedResumableStatus);
    }

    private BatchControl createBatch(Long id, String status, String failStage, int retryCount) {
        BatchControl batch = new BatchControl();
        batch.setId(id);
        batch.setStatus(status);
        batch.setFailStage(failStage);
        batch.setRetryCount(retryCount);
        return batch;
    }

    /** 断言 FAILED 在同一规则下只能是可重试或终态失败之一。 */
    private void assertFailureClassification(BatchClaimService claimService, FailStage failStage,
            int retryCount, boolean retryable) {
        BatchControl batch = createBatch((long) retryCount + failStage.ordinal() + 10L,
                BatchStatus.FAILED.name(), failStage.name(), retryCount);

        Assert.assertEquals(retryable, claimService.isRetryableFailure(batch));
        Assert.assertEquals(!retryable, claimService.isTerminalFailure(batch));
    }

    private StubControlService readyCandidates(int count) {
        List<BatchControl> candidates = new ArrayList<BatchControl>();
        for (int i = 1; i <= count; i++) {
            candidates.add(createBatch((long) i, BatchStatus.READY.name(), null, 0));
        }
        StubControlService controlService = new StubControlService();
        controlService.setCandidates(candidates);
        controlService.setClaimReadyResult(true);
        return controlService;
    }

    private List<Long> batchIds(List<BatchControl> batches) {
        List<Long> ids = new ArrayList<Long>();
        for (BatchControl batch : batches) {
            ids.add(batch.getId());
        }
        return ids;
    }

    private static class StubControlService implements ControlService {

        private List<BatchControl> candidates = Collections.emptyList();
        private boolean claimReadyResult;
        private boolean retryFailedToReadyResult;
        private boolean markTimedOutResult;
        private boolean retryFailedCalled;
        private boolean claimFailedForRetryResult;
        private boolean claimFailedForRetryCalled;
        private FailStage resumeFailStage;
        private BatchStatus resumeStatus;
        private boolean markTimedOutCalled;
        private String timedOutWorkerId;
        private Timestamp timedOutClaimTime;
        private boolean throwOnListCandidates;
        private boolean claimResumableResult;
        private BatchStatus claimedResumableStatus;
        private int requestedCandidateLimit;
        private final List<Long> failedReadyBatchIds = new ArrayList<Long>();
        private boolean claimBatchForCleanResult;
        private boolean claimCleaningHandoffResult;
        private boolean claimCleaningHandoffCalled;
        private boolean markTimedOutCleaningResult;
        private boolean markTimedOutCleaningCalled;

        void setCandidates(List<BatchControl> candidates) {
            this.candidates = candidates;
        }

        void setClaimReadyResult(boolean result) {
            this.claimReadyResult = result;
        }

        void setRetryFailedToReadyResult(boolean result) {
            this.retryFailedToReadyResult = result;
        }

        void setClaimFailedForRetryResult(boolean result) {
            this.claimFailedForRetryResult = result;
        }

        void setMarkTimedOutResult(boolean result) {
            this.markTimedOutResult = result;
        }

        void setThrowOnListCandidates(boolean throwOnListCandidates) {
            this.throwOnListCandidates = throwOnListCandidates;
        }

        void setClaimResumableResult(boolean claimResumableResult) {
            this.claimResumableResult = claimResumableResult;
        }

        @Override
        public List<BatchControl> listClaimCandidates(Long taskId, Timestamp runningTimeoutBefore, int maxRetryCount, int limit) {
            if (throwOnListCandidates) {
                throw new RuntimeException("listClaimCandidates failed");
            }
            this.requestedCandidateLimit = limit;
            List<BatchControl> result = new ArrayList<BatchControl>();
            for (BatchControl candidate : candidates) {
                // 模拟生产查询：Clean 阶段断点和失败均不得被 TaskEngine 抢占。
                if (BatchStatus.VERIFY_DONE.name().equals(candidate.getStatus())
                        || (BatchStatus.FAILED.name().equals(candidate.getStatus())
                        && FailStage.CLEAN.name().equals(candidate.getFailStage()))) {
                    continue;
                }
                result.add(candidate);
                if (result.size() >= limit) {
                    break;
                }
            }
            return result;
        }

        @Override
        public boolean claimReadyBatch(Long batchId, String workerId, Timestamp claimTime) {
            return claimReadyResult && !failedReadyBatchIds.contains(batchId);
        }

        @Override
        public boolean claimResumableBatch(Long batchId, BatchStatus status, String workerId,
                Timestamp claimTime, Timestamp updateTimeoutBefore) {
            claimedResumableStatus = status;
            return claimResumableResult;
        }

        @Override
        public boolean retryFailedBatchToReady(Long batchId, int maxRetryCount) {
            retryFailedCalled = true;
            return retryFailedToReadyResult;
        }

        @Override
        public boolean claimFailedBatchForRetry(Long batchId, FailStage failStage, BatchStatus resumeStatus,
                String workerId, Timestamp claimTime, int maxRetryCount) {
            claimFailedForRetryCalled = true;
            this.resumeFailStage = failStage;
            this.resumeStatus = resumeStatus;
            return claimFailedForRetryResult;
        }

        @Override
        public boolean markTimedOutRunningBatchFailed(Long batchId, String workerId,
                Timestamp claimTime, Timestamp runningTimeoutBefore) {
            markTimedOutCalled = true;
            timedOutWorkerId = workerId;
            timedOutClaimTime = claimTime;
            return markTimedOutResult;
        }

        @Override
        public Long createTask(TaskControl task) { return null; }

        @Override
        public Long createBatch(BatchControl batch) { return null; }

        @Override
        public Long createItem(ItemControl item) { return null; }

        @Override
        public boolean updateTaskStatus(Long taskId, TaskStatus fromStatus, TaskStatus toStatus, String failReason) { return false; }

        @Override
        public boolean updateTaskTotalBatchCount(Long taskId, int totalBatchCount) { return false; }

        @Override
        public boolean updateTaskSuccessBatchCount(Long taskId, int count) { return false; }

        @Override
        public boolean updateTaskFailedBatchCount(Long taskId, int count) { return false; }

        /** {@inheritDoc} */
        @Override
        public boolean reconcileTaskBatchCounts(Long taskId, int expectedSuccessBatchCount,
                int expectedFailedBatchCount, int successBatchCount, int failedBatchCount) {
            return false;
        }

        @Override
        public boolean updateBatchStatus(Long batchId, BatchStatus fromStatus, BatchStatus toStatus, FailStage failStage, String failReason) { return false; }

        @Override
        public boolean updateItemSyncResult(Long itemId, int readCount, int writeCount, ItemSyncStatus syncStatus, String failReason) { return false; }

        @Override
        public boolean updateItemVerifyResult(Long itemId, ItemVerifyStatus verifyStatus, String verifyMessage) { return false; }

        @Override
        public boolean updateItemCleanResult(Long itemId, int cleanCount, ItemCleanStatus cleanStatus, String failReason) { return false; }

        @Override
        public boolean updateItemCleanResultByOwner(Long itemId, Long batchId, String workerId, Timestamp claimTime,
                BatchStatus ownerStatus, int cleanCount,
                ItemCleanStatus cleanStatus, String failReason) { return false; }

        @Override
        public boolean updateItemCleanProgress(Long itemId, int expectedOffset, int cleanOffset,
                int cleanCount, ItemCleanStatus cleanStatus, String failReason) {
            throw new UnsupportedOperationException("BatchClaimService测试不覆盖Clean进度");
        }

        @Override
        public TaskControl getTask(Long taskId) { return null; }

        @Override
        public BatchControl getBatch(Long batchId) { return null; }

        @Override
        public List<BatchControl> listBatches(Long taskId) { return null; }

        @Override
        public List<BatchControl> listBatches(Long taskId, BatchStatus status) { return null; }

        @Override
        public List<BatchControl> listExecutableClaimCandidates(Long taskId, int maxRetryCount, int limit) { return null; }

        @Override
        public boolean hasActiveBatches() { return false; }
        /** {@inheritDoc} */
        @Override public boolean hasRunningSyncBatches() { return false; }
        /** {@inheritDoc} */
        @Override public boolean touchBatchHeartbeatByOwner(Long batchId, String workerId,
                Timestamp claimTime, BatchStatus ownerStatus) {
            return false;
        }

        @Override
        public List<TaskControl> listExecutableTasks(int maxRetryCount, int limit) { return null; }

        @Override
        public List<TaskControl> listExecutableTasks(Timestamp runningTimeoutBefore,
                int maxRetryCount, int limit) { return listExecutableTasks(maxRetryCount, limit); }

        @Override
        public boolean updateBatchStatusByOwner(Long batchId, String workerId, Timestamp claimTime, BatchStatus fromStatus, BatchStatus toStatus, FailStage failStage, String failReason) { return false; }

        @Override
        public List<BatchControl> listTimedOutCleaningBatches(Timestamp cleaningTimeoutBefore,
                int limit) {
            throw new UnsupportedOperationException("BatchClaimService测试不覆盖Clean超时恢复");
        }

        @Override
        public boolean markTimedOutCleaningBatchFailed(Long batchId,
                Timestamp cleaningTimeoutBefore) {
            markTimedOutCleaningCalled = true;
            return markTimedOutCleaningResult;
        }

        @Override
        public List<BatchControl> listCleanableBatches(int maxRetryCount, int limit) {
            throw new UnsupportedOperationException("BatchClaimService测试不覆盖Clean调度");
        }

        @Override
        public List<Long> listCleanableTaskIds(int maxRetryCount, int limit) {
            throw new UnsupportedOperationException("BatchClaimService测试不覆盖Clean调度");
        }

        @Override
        public List<BatchControl> listCleanableBatches(Long taskId, int maxRetryCount, int limit) {
            throw new UnsupportedOperationException("BatchClaimService测试不覆盖Clean调度");
        }

        @Override
        public boolean claimBatchForClean(Long batchId, String workerId,
                Timestamp claimTime, int maxRetryCount) {
            return claimBatchForCleanResult;
        }

        /** {@inheritDoc} */
        @Override
        public boolean claimCleaningBatchForHandoff(Long batchId, String currentWorkerId,
                Timestamp currentClaimTime, String workerId, Timestamp claimTime) {
            claimCleaningHandoffCalled = true;
            return claimCleaningHandoffResult;
        }

        @Override
        public List<ItemControl> listItems(Long batchId) { return null; }

        @Override
        public List<ItemControl> listItems(Long batchId, String objectType) { return null; }
    }
}
