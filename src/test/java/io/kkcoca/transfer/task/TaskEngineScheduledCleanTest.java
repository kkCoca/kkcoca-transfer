package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.stage.clean.CleanSubmitResult;
import io.kkcoca.transfer.stage.clean.CleanSubmitStatus;
import io.kkcoca.transfer.stage.clean.ItemCleanCommand;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import org.junit.Assert;
import org.junit.Test;

import java.sql.Timestamp;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * TaskEngine Scheduled Clean 编排测试。
 *
 * @author by AI.Coding
 * @date 2026-08-26
 */
public class TaskEngineScheduledCleanTest {

    /** 仅有普通 READY Transfer Task 时不得进入关闭阶段 Clean 汇总。 */
    @Test
    public void shouldIgnoreReadyTransferTaskWhenSummarizingCompletedCleanTasks() {
        ControlService controlService = mock(ControlService.class);
        TaskControl readyTask = new TaskControl();
        readyTask.setId(100L);
        readyTask.setStatus(TaskStatus.READY.name());
        when(controlService.listCleanableTaskIds(anyInt(), anyInt())).thenReturn(Collections.emptyList());
        when(controlService.listExecutableTasks(any(Timestamp.class), anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(readyTask));
        when(controlService.getTask(readyTask.getId())).thenReturn(readyTask);
        when(controlService.listBatchSummaries(readyTask.getId())).thenReturn(Collections.emptyList());

        TaskEngine engine = new TaskEngine();
        engine.setControlService(controlService);

        Assert.assertTrue("普通READY任务不属于Scheduled Clean关闭汇总范围",
                engine.summarizeCompletedCleanTasks());
        verify(controlService, never()).listExecutableTasks(any(Timestamp.class), anyInt(), anyInt());
    }

    /** VERIFY_DONE 应由 BatchClaimService 原子领取并逐项提交 Scheduled Item。 */
    @Test
    public void shouldClaimSubmitAndCompleteScheduledCleanBatch() {
        Fixture fixture = fixture(BatchStatus.VERIFY_DONE, "batch-worker", CleanSubmitStatus.ACCEPTED);
        when(fixture.itemCleanExecutor.hasActiveItems(anyLong(), anyString(), any(Timestamp.class)))
                .thenReturn(false);
        when(fixture.itemCleanExecutor.trySubmit(any(ItemCleanCommand.class))).thenAnswer(invocation -> {
            fixture.item.setCleanStatus(ItemCleanStatus.CLEANED.name());
            return CleanSubmitResult.of(CleanSubmitStatus.ACCEPTED, null);
        });

        fixture.engine.continueCleanDuringDraining();

        verify(fixture.controlService).claimBatchForClean(eq(fixture.batch.getId()),
                org.mockito.ArgumentMatchers.startsWith("clean_"), any(Timestamp.class), anyInt());
        verify(fixture.itemCleanExecutor).trySubmit(any(ItemCleanCommand.class));
        verify(fixture.controlService).updateBatchStatusByOwner(eq(fixture.batch.getId()), anyString(),
                any(Timestamp.class), eq(BatchStatus.CLEANING), eq(BatchStatus.CLEAN_DONE), eq(null), eq(null));
        verify(fixture.controlService).updateBatchStatusByOwner(eq(fixture.batch.getId()), anyString(),
                any(Timestamp.class), eq(BatchStatus.CLEAN_DONE), eq(BatchStatus.DONE), eq(null), eq(null));
    }

    /** 混合模式 CLEANING 应按 BatchExecutor 原 owner CAS handoff。 */
    @Test
    public void shouldHandoffMixedModeCleaningBatch() {
        Fixture fixture = fixture(BatchStatus.CLEANING, "batch-worker", CleanSubmitStatus.FULL);
        Timestamp originalClaimTime = fixture.batch.getClaimTime();

        fixture.engine.continueCleanDuringDraining();

        verify(fixture.controlService).claimCleaningBatchForHandoff(eq(fixture.batch.getId()),
                eq("batch-worker"), eq(originalClaimTime),
                org.mockito.ArgumentMatchers.startsWith("clean_"), any(Timestamp.class));
        verify(fixture.controlService, never()).updateBatchStatusByOwner(eq(fixture.batch.getId()), anyString(),
                any(Timestamp.class), eq(BatchStatus.CLEANING), eq(BatchStatus.CLEAN_DONE), any(), any());
    }

    /** REJECTED 必须按当前 owner 明确落为 FAILED/CLEAN。 */
    @Test
    public void shouldMarkBatchFailedWhenItemSubmissionRejected() {
        Fixture fixture = fixture(BatchStatus.VERIFY_DONE, "batch-worker", CleanSubmitStatus.REJECTED);

        fixture.engine.continueCleanDuringDraining();

        verify(fixture.controlService, atLeastOnce()).updateBatchStatusByOwner(eq(fixture.batch.getId()),
                anyString(), any(Timestamp.class), eq(BatchStatus.CLEANING), eq(BatchStatus.FAILED),
                eq(io.kkcoca.transfer.control.enums.FailStage.CLEAN), anyString());
    }

    /** 无 Scheduled Item 的 VERIFY_DONE 批次应直接完成 Batch 状态链。 */
    @Test
    public void shouldCompleteBatchWithoutScheduledItems() {
        Fixture fixture = fixture(BatchStatus.VERIFY_DONE, "batch-worker", CleanSubmitStatus.ACCEPTED);
        when(fixture.controlService.listItems(fixture.batch.getId())).thenReturn(Collections.emptyList());

        fixture.engine.continueCleanDuringDraining();

        verify(fixture.itemCleanExecutor, never()).trySubmit(any(ItemCleanCommand.class));
        verify(fixture.controlService).updateBatchStatusByOwner(eq(fixture.batch.getId()), anyString(),
                any(Timestamp.class), eq(BatchStatus.CLEANING), eq(BatchStatus.CLEAN_DONE), eq(null), eq(null));
    }

    /** 当前 owner 仍有物理 Item 时不得重复提交、handoff 或提前聚合。 */
    @Test
    public void shouldKeepCleaningWhileCurrentOwnerHasActiveItems() {
        Fixture fixture = fixture(BatchStatus.CLEANING, "clean-foreign", CleanSubmitStatus.ACCEPTED);
        when(fixture.itemCleanExecutor.hasActiveItems(fixture.batch.getId(), fixture.batch.getWorkerId(),
                fixture.batch.getClaimTime())).thenReturn(true);

        fixture.engine.continueCleanDuringDraining();

        verify(fixture.itemCleanExecutor, never()).trySubmit(any(ItemCleanCommand.class));
        verify(fixture.controlService, never()).updateBatchStatusByOwner(eq(fixture.batch.getId()), anyString(),
                any(Timestamp.class), any(BatchStatus.class), any(BatchStatus.class), any(), any());
    }

    /** FULL 只保留 CLEANING 和 NOT_CLEANED 事实，下一轮继续，不得标记失败。 */
    @Test
    public void shouldKeepCleaningWhenExecutorIsFull() {
        Fixture fixture = fixture(BatchStatus.VERIFY_DONE, "batch-worker", CleanSubmitStatus.FULL);

        fixture.engine.continueCleanDuringDraining();

        verify(fixture.controlService, never()).updateBatchStatusByOwner(eq(fixture.batch.getId()), anyString(),
                any(Timestamp.class), eq(BatchStatus.CLEANING), eq(BatchStatus.FAILED), any(), any());
        verify(fixture.controlService, never()).updateBatchStatusByOwner(eq(fixture.batch.getId()), anyString(),
                any(Timestamp.class), eq(BatchStatus.CLEANING), eq(BatchStatus.CLEAN_DONE), any(), any());
    }

    /** 创建 Scheduled Clean 编排测试夹具。 */
    private Fixture fixture(BatchStatus status, String workerId, CleanSubmitStatus submitStatus) {
        Fixture fixture = new Fixture();
        fixture.controlService = mock(ControlService.class);
        fixture.itemCleanExecutor = mock(ItemCleanExecutor.class);
        CleanModeResolver resolver = mock(CleanModeResolver.class);
        fixture.batch = new BatchControl();
        fixture.batch.setId(200L);
        fixture.batch.setTaskId(100L);
        fixture.batch.setStatus(status.name());
        fixture.batch.setWorkerId(workerId);
        fixture.batch.setClaimTime(new Timestamp(1000L));
        fixture.item = new ItemControl();
        fixture.item.setId(300L);
        fixture.item.setBatchId(fixture.batch.getId());
        fixture.item.setObjectType("ScheduledChild");
        fixture.item.setCleanStatus(ItemCleanStatus.NOT_CLEANED.name());
        TaskControl task = new TaskControl();
        task.setId(fixture.batch.getTaskId());
        task.setStatus(TaskStatus.DONE.name());
        task.setTotalBatchCount(1);
        task.setSuccessBatchCount(1);
        when(fixture.controlService.hasRunningSyncBatches()).thenReturn(false);
        when(fixture.controlService.listTimedOutCleaningBatches(any(Timestamp.class), anyInt()))
                .thenReturn(Collections.emptyList());
        when(fixture.controlService.listCleanableTaskIds(anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(fixture.batch.getTaskId()));
        when(fixture.controlService.listCleanableBatches(eq(fixture.batch.getTaskId()), anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(fixture.batch));
        when(fixture.controlService.listItems(fixture.batch.getId()))
                .thenReturn(Collections.singletonList(fixture.item));
        when(fixture.controlService.claimBatchForClean(anyLong(), anyString(), any(Timestamp.class), anyInt()))
                .thenReturn(true);
        when(fixture.controlService.claimCleaningBatchForHandoff(anyLong(), anyString(), any(Timestamp.class),
                anyString(), any(Timestamp.class))).thenReturn(true);
        when(fixture.controlService.updateBatchStatusByOwner(anyLong(), anyString(), any(Timestamp.class),
                any(BatchStatus.class), any(BatchStatus.class), any(), any())).thenReturn(true);
        when(fixture.controlService.getTask(fixture.batch.getTaskId())).thenReturn(task);
        when(fixture.controlService.listExecutableTasks(any(Timestamp.class), anyInt(), anyInt()))
                .thenReturn(Collections.emptyList());
        when(resolver.isTableScheduled(fixture.item.getObjectType())).thenReturn(true);
        when(resolver.isInline(fixture.item.getObjectType())).thenReturn(false);
        when(fixture.itemCleanExecutor.trySubmit(any(ItemCleanCommand.class)))
                .thenReturn(CleanSubmitResult.of(submitStatus, null));
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(fixture.controlService);
        fixture.engine = new TaskEngine();
        fixture.engine.setControlService(fixture.controlService);
        fixture.engine.setBatchClaimService(claimService);
        fixture.engine.setItemCleanExecutor(fixture.itemCleanExecutor);
        fixture.engine.setCleanModeResolver(resolver);
        return fixture;
    }

    /** Scheduled Clean 测试夹具。 */
    private static class Fixture {
        private TaskEngine engine;
        private ControlService controlService;
        private ItemCleanExecutor itemCleanExecutor;
        private BatchControl batch;
        private ItemControl item;
    }
}
