package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferRequest;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import io.kkcoca.transfer.stage.produce.ProduceStage;
import io.kkcoca.transfer.task.dto.ProduceResult;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import org.junit.Assert;
import org.junit.Test;

import java.util.Collections;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * TaskEngine 调度边界测试。
 *
 * @author by AI.Coding
 * @date 2026-08-26
 */
public class TaskEngineTest {

    @Test
    public void emptyTaskShouldCompleteWithoutDispatchingSyncOrClean() {
        ProduceStage produceStage = mock(ProduceStage.class);
        TransferRequest request = new TransferRequest();
        when(produceStage.produce(request)).thenReturn(ProduceResult.success(101L, 500, 0, 0));
        TaskEngine engine = new TaskEngine();
        engine.setProduceStage(produceStage);

        Assert.assertEquals(TaskStatus.DONE, engine.createTask(request).getTaskStatus());
        // 未装配 Batch/Clean 执行器；空任务不得访问这些执行依赖。
        TaskExecuteResult result = engine.runTask(request);
        Assert.assertTrue(result.isSuccess());
        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(TaskStatus.DONE, result.getTaskStatus());
        Assert.assertEquals(0, result.getTotalBatchCount());
    }

    /** 创建任务时应只委托生产阶段并转换成功结果。 */
    @Test
    public void createTaskShouldDelegateToProduceStageAndConvertResult() {
        ProduceStage produceStage = mock(ProduceStage.class);
        TransferRequest request = new TransferRequest();
        when(produceStage.produce(request)).thenReturn(ProduceResult.success(101L, 500, 3, 2));
        TaskEngine engine = new TaskEngine();
        engine.setProduceStage(produceStage);

        TaskExecuteResult result = engine.createTask(request);

        verify(produceStage).produce(request);
        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(Long.valueOf(101L), result.getTaskId());
        Assert.assertEquals(2, result.getTotalBatchCount());
    }

    /** 创建任务失败时应保留生产阶段返回的任务 ID 和失败原因。 */
    @Test
    public void createTaskShouldConvertProduceStageFailure() {
        ProduceStage produceStage = mock(ProduceStage.class);
        when(produceStage.produce(null)).thenReturn(ProduceResult.failure(102L, "批次生产失败"));
        TaskEngine engine = new TaskEngine();
        engine.setProduceStage(produceStage);

        TaskExecuteResult result = engine.createTask(null);

        verify(produceStage).produce(null);
        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(Long.valueOf(102L), result.getTaskId());
        Assert.assertEquals("批次生产失败", result.getFailReason());
    }

    /** 物理 Batch 或 Item 活跃时窗口均不得完成 DRAINING。 */
    @Test
    public void hasActiveBatchesShouldIncludeBothExecutors() {
        ControlService controlService = mock(ControlService.class);
        BatchExecutor batchExecutor = mock(BatchExecutor.class);
        ItemCleanExecutor itemCleanExecutor = mock(ItemCleanExecutor.class);
        when(batchExecutor.hasActiveWork()).thenReturn(false);
        when(controlService.hasActiveBatches()).thenReturn(false);
        when(itemCleanExecutor.hasActiveWork()).thenReturn(true);
        TaskEngine engine = new TaskEngine();
        engine.setControlService(controlService);
        engine.setBatchExecutor(batchExecutor);
        engine.setItemCleanExecutor(itemCleanExecutor);

        Assert.assertTrue(engine.hasActiveBatches());
    }

    /** 启动调度时应让 ItemCleanExecutor 回到 Sync 阶段并保持执行器生命周期。 */
    @Test
    public void startDispatchShouldEnterSyncPhaseWithoutShuttingDownCleanExecutor() throws Exception {
        ControlService controlService = mock(ControlService.class);
        ItemCleanExecutor itemCleanExecutor = mock(ItemCleanExecutor.class);
        when(controlService.listExecutableTasks(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(java.util.Collections.emptyList());
        when(controlService.hasRunningSyncBatches()).thenReturn(false);
        when(controlService.listTimedOutCleaningBatches(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt())).thenReturn(java.util.Collections.emptyList());
        when(controlService.listCleanableTaskIds(org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt())).thenReturn(java.util.Collections.emptyList());
        TaskEngine engine = new TaskEngine();
        engine.setControlService(controlService);
        engine.setItemCleanExecutor(itemCleanExecutor);
        engine.setDispatchIdleWaitMillis(1L);

        engine.startDispatch();
        Thread.sleep(20L);
        engine.stopDispatch();
        engine.awaitDispatchStopped(1L, java.util.concurrent.TimeUnit.SECONDS);
        engine.shutdown();

        verify(itemCleanExecutor).enterSyncPhase();
    }

    /** FAILED 批次绝对汇总必须委托 BatchClaimService 判断是否终态。 */
    @Test
    public void summarizeCompletedCleanTasksShouldDelegateFailureClassification() {
        Long taskId = 103L;
        ControlService controlService = mock(ControlService.class);
        BatchClaimService batchClaimService = mock(BatchClaimService.class);
        TaskControl task = new TaskControl();
        task.setId(taskId);
        task.setStatus(TaskStatus.RUNNING.name());
        task.setTotalBatchCount(1);
        task.setSuccessBatchCount(0);
        task.setFailedBatchCount(0);
        BatchControl failedBatch = new BatchControl();
        failedBatch.setId(201L);
        failedBatch.setStatus(BatchStatus.FAILED.name());
        failedBatch.setFailStage(FailStage.BATCH_CREATE.name());
        failedBatch.setRetryCount(0);
        when(controlService.listCleanableTaskIds(anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(taskId));
        when(controlService.getTask(taskId)).thenReturn(task);
        when(controlService.listBatchSummaries(taskId)).thenReturn(Collections.singletonList(failedBatch));
        when(controlService.reconcileTaskBatchCounts(taskId, 0, 0, 0, 1)).thenReturn(true);
        when(controlService.updateTaskStatus(taskId, TaskStatus.RUNNING, TaskStatus.FAILED, "全部批次失败"))
                .thenReturn(true);
        when(batchClaimService.isTerminalFailure(failedBatch)).thenReturn(true);
        TaskEngine engine = new TaskEngine();
        engine.setControlService(controlService);
        engine.setBatchClaimService(batchClaimService);

        Assert.assertTrue(engine.summarizeCompletedCleanTasks());

        verify(batchClaimService).isTerminalFailure(failedBatch);
        verify(controlService).reconcileTaskBatchCounts(taskId, 0, 0, 0, 1);
    }
}
