package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemSyncStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.service.ControlService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * TransferProgress 账本聚合单元测试，验证从控制账本查询的汇总值与 Item 一致。
 *
 * @author by AI.Coding
 * @date 2026-09-10
 */
class TransferProgressTest {

    /** 验证正常任务的批次计数和 Item 计数聚合。 */
    @Test
    void shouldAggregateBatchAndItemCountsFromLedger() {
        ControlService controlService = mock(ControlService.class);
        TaskControl task = createTask(1001L, 4, 1, 0);
        when(controlService.getTask(1001L)).thenReturn(task);
        // 模拟 2 个 Batch，每个 Batch 2 个 Item
        BatchControl batch1 = createBatch(2001L, 1001L);
        BatchControl batch2 = createBatch(2002L, 1001L);
        when(controlService.listBatches(1001L)).thenReturn(Arrays.asList(batch1, batch2));
        when(controlService.listItems(2001L)).thenReturn(Arrays.asList(
                createItem(50, 50, 50, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.CLEANED),
                createItem(56, 56, 56, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.CLEANED)
        ));
        when(controlService.listItems(2002L)).thenReturn(Arrays.asList(
                createItem(30, 30, 30, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.CLEANED),
                createItem(20, 20, 20, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.SKIPPED)
        ));

        TransferProgress snapshot = TransferProgress.of(controlService, 1001L);

        assertEquals(4, snapshot.getTotalBatchCount());
        assertEquals(1, snapshot.getSuccessBatchCount());
        assertEquals(0, snapshot.getFailedBatchCount());
        assertEquals(1, snapshot.getCompletedBatchCount());
        // readCount = 50 + 56 + 30 + 20 = 156
        assertEquals(156, snapshot.getReadCount());
        // writeCount = 50 + 56 + 30 + 20 = 156
        assertEquals(156, snapshot.getWriteCount());
        // cleanCount = 50 + 56 + 30 + 0 = 136 (最后一个 Item 是 SKIPPED, cleanCount=20)
        // 实际上 SKIPPED Item 的 cleanCount 是设置的值，不是 0
        assertEquals(156, snapshot.getCleanCount());
        // progress = 1 * 100 / 4 = 25
        assertEquals(25, snapshot.getProgressPercent());
    }

    /** 验证空任务返回全零快照。 */
    @Test
    void shouldReturnEmptySnapshotForNullTask() {
        ControlService controlService = mock(ControlService.class);
        when(controlService.getTask(anyLong())).thenReturn(null);

        TransferProgress snapshot = TransferProgress.of(controlService, 9999L);

        assertEquals(0, snapshot.getTotalBatchCount());
        assertEquals(0, snapshot.getSuccessBatchCount());
        assertEquals(0, snapshot.getFailedBatchCount());
        assertEquals(0, snapshot.getReadCount());
        assertEquals(0, snapshot.getWriteCount());
        assertEquals(0, snapshot.getCleanCount());
        assertEquals(0, snapshot.getProgressPercent());
    }

    /** 验证 null 参数返回全零快照。 */
    @Test
    void shouldReturnEmptySnapshotForNullArguments() {
        TransferProgress snapshot = TransferProgress.of(null, 1001L);

        assertEquals(0, snapshot.getTotalBatchCount());
        assertEquals(0, snapshot.getReadCount());
    }

    /** 验证全部 Batch 完成时进度为 100%。 */
    @Test
    void shouldCalculateFullProgressWhenAllBatchesCompleted() {
        ControlService controlService = mock(ControlService.class);
        TaskControl task = createTask(1001L, 4, 3, 1);
        when(controlService.getTask(1001L)).thenReturn(task);
        when(controlService.listBatches(1001L)).thenReturn(Collections.<BatchControl>emptyList());

        TransferProgress snapshot = TransferProgress.of(controlService, 1001L);

        assertEquals(4, snapshot.getCompletedBatchCount());
        assertEquals(100, snapshot.getProgressPercent());
    }

    /** 验证复用已获取 TaskControl 的工厂方法。 */
    @Test
    void shouldReuseTaskControlWithoutRedundantQuery() {
        ControlService controlService = mock(ControlService.class);
        TaskControl task = createTask(1001L, 2, 1, 0);
        when(controlService.listBatches(1001L)).thenReturn(Collections.<BatchControl>emptyList());

        TransferProgress snapshot = TransferProgress.of(controlService, task);

        assertEquals(2, snapshot.getTotalBatchCount());
        assertEquals(1, snapshot.getSuccessBatchCount());
        assertEquals(0, snapshot.getFailedBatchCount());
        assertEquals(0, snapshot.getReadCount());
    }

    /** 验证 null 字段安全归一化为零。 */
    @Test
    void shouldNormalizeNullCountsToZero() {
        ControlService controlService = mock(ControlService.class);
        TaskControl task = new TaskControl();
        task.setId(1001L);
        // totalBatchCount, successBatchCount, failedBatchCount 均为 null
        when(controlService.listBatches(1001L)).thenReturn(Collections.<BatchControl>emptyList());

        TransferProgress snapshot = TransferProgress.of(controlService, task);

        assertEquals(0, snapshot.getTotalBatchCount());
        assertEquals(0, snapshot.getSuccessBatchCount());
        assertEquals(0, snapshot.getFailedBatchCount());
    }

    // ==================== 辅助方法 ====================

    /** 创建 TaskControl。 */
    private TaskControl createTask(long taskId, int totalBatchCount, int successBatchCount, int failedBatchCount) {
        TaskControl task = new TaskControl();
        task.setId(taskId);
        task.setTotalBatchCount(totalBatchCount);
        task.setSuccessBatchCount(successBatchCount);
        task.setFailedBatchCount(failedBatchCount);
        return task;
    }

    /** 创建 BatchControl。 */
    private BatchControl createBatch(long batchId, long taskId) {
        BatchControl batch = new BatchControl();
        batch.setId(batchId);
        batch.setTaskId(taskId);
        return batch;
    }

    /** 创建带完整状态的 ItemControl。 */
    private ItemControl createItem(int readCount, int writeCount, int cleanCount,
            ItemSyncStatus syncStatus, ItemVerifyStatus verifyStatus, ItemCleanStatus cleanStatus) {
        ItemControl item = new ItemControl();
        item.setReadCount(readCount);
        item.setWriteCount(writeCount);
        item.setCleanCount(cleanCount);
        item.setSyncStatus(syncStatus.name());
        item.setVerifyStatus(verifyStatus.name());
        item.setCleanStatus(cleanStatus.name());
        return item;
    }
}
