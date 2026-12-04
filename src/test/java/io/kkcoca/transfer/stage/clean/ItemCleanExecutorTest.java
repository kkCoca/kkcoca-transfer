package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.stage.clean.transaction.CleanTransactionExecutor;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Item 分段清理执行器测试，验证事务检查点、失败保留和断点恢复。
 *
 * @author by AI.Coding
 * @date 2026-07-12
 */
public class ItemCleanExecutorTest {

    /** 控制账本服务。 */
    private ControlService controlService;
    /** 清理事务执行器。 */
    private CleanTransactionExecutor transactionExecutor;
    /** 已提交进度记录。 */
    private List<ProgressRecord> progressRecords;

    /**
     * 初始化直接执行回调的事务桩和进度记录器。
     */
    @Before
    public void setUp() {
        controlService = mock(ControlService.class);
        transactionExecutor = mock(CleanTransactionExecutor.class);
        progressRecords = new ArrayList<ProgressRecord>();
        when(transactionExecutor.execute(any(Supplier.class))).thenAnswer(new Answer<Object>() {
            /** {@inheritDoc} */
            @Override
            public Object answer(InvocationOnMock invocation) {
                Supplier<?> callback = invocation.getArgument(0);
                return callback.get();
            }
        });
        when(controlService.updateItemCleanProgress(anyLong(), anyInt(), anyInt(), anyInt(),
                any(ItemCleanStatus.class), isNull())).thenAnswer(new Answer<Boolean>() {
            /** {@inheritDoc} */
            @Override
            public Boolean answer(InvocationOnMock invocation) {
                progressRecords.add(new ProgressRecord(invocation.getArgument(1),
                        invocation.getArgument(2), invocation.getArgument(3),
                        invocation.getArgument(4)));
                return true;
            }
        });
        when(controlService.updateItemCleanResult(anyLong(), anyInt(),
                any(ItemCleanStatus.class), anyString())).thenReturn(true);
        when(controlService.updateItemCleanResultByOwner(anyLong(), anyLong(), anyString(),
                any(Timestamp.class), any(BatchStatus.class), anyInt(),
                any(ItemCleanStatus.class), anyString())).thenReturn(true);
        when(controlService.touchBatchHeartbeatByOwner(anyLong(), anyString(), any(Timestamp.class),
                any(BatchStatus.class)))
                .thenReturn(true);
    }

    /**
     * 一万二千个 ID 应拆为三个事务，并仅在最后一段标记 CLEANED。
     */
    @Test
    public void cleanShouldCommitProgressByTransactionSize() {
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);

        ObjectCleanResult result = executor.clean(createItem(12000, 0, 0));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(12000, result.getCleanCount());
        Assert.assertEquals(3, cleaner.getRequests().size());
        assertProgress(0, 0, 5000, 5000, ItemCleanStatus.NOT_CLEANED);
        assertProgress(1, 5000, 10000, 10000, ItemCleanStatus.NOT_CLEANED);
        assertProgress(2, 10000, 12000, 12000, ItemCleanStatus.CLEANED);
    }

    /**
     * Scheduler Clean 每个已提交分段都应在同一事务中刷新批次 owner 心跳。
     */
    @Test
    public void cleanShouldTouchOwnedBatchHeartbeatAfterEachCommittedChunk() {
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        Timestamp claimTime = new Timestamp(1234000L);

        ObjectCleanResult result = executor.clean(createItem(12000, 0, 0), "clean-worker", claimTime);

        Assert.assertFalse(result.hasFailure());
        verify(controlService, times(3)).touchBatchHeartbeatByOwner(
                200L, "clean-worker", claimTime, BatchStatus.CLEANING);
    }

    /** Inline Clean 必须使用 CLEANING owner，禁止失效 Consumer 提交删除和 Item 检查点。 */
    @Test
    public void cleanShouldUseCleaningOwnerForInlineClean() {
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        Timestamp claimTime = new Timestamp(1234000L);

        ObjectCleanResult result = executor.clean(
                createItem(2, 0, 0), "inline-worker", claimTime, BatchStatus.CLEANING);

        Assert.assertFalse(result.hasFailure());
        verify(controlService).touchBatchHeartbeatByOwner(
                200L, "inline-worker", claimTime, BatchStatus.CLEANING);
    }

    /**
     * Clean owner 心跳被拒绝时应回滚当前分段，且旧 worker 不得覆盖 Item 状态。
     */
    @Test
    public void cleanShouldNotMarkItemFailedAfterOwnershipIsLost() {
        when(controlService.touchBatchHeartbeatByOwner(anyLong(), anyString(), any(Timestamp.class),
                any(BatchStatus.class)))
                .thenReturn(false);
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        ItemControl item = createItem(2, 0, 0);

        ObjectCleanResult result = executor.clean(item, "stale-worker", new Timestamp(1234000L));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("owner已失效"));
        verify(controlService, never()).updateItemCleanResult(anyLong(), anyInt(),
                any(ItemCleanStatus.class), anyString());
    }

    /** Inline Clean 的旧 Consumer 必须在发出 DELETE 前被 CLEANING owner fencing。 */
    @Test
    public void inlineCleanShouldRejectStaleOwnerBeforeDelete() {
        when(controlService.touchBatchHeartbeatByOwner(anyLong(), anyString(), any(Timestamp.class),
                any(BatchStatus.class))).thenReturn(false);
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        Timestamp claimTime = new Timestamp(1234000L);

        ObjectCleanResult result = executor.clean(
                createItem(2, 0, 0), "stale-inline-worker", claimTime, BatchStatus.CLEANING);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("owner已失效"));
        Assert.assertTrue("Inline owner 失效时不得调用业务删除", cleaner.getRequests().isEmpty());
        verify(controlService).touchBatchHeartbeatByOwner(
                200L, "stale-inline-worker", claimTime, BatchStatus.CLEANING);
    }

    /**
     * 已提交五千个 ID 的 item 应从第六千个位置继续，不重复清理前段。
     */
    @Test
    public void cleanShouldResumeFromCommittedOffset() {
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);

        ObjectCleanResult result = executor.clean(createItem(12000, 5000, 5000));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(12000, result.getCleanCount());
        Assert.assertEquals("5001", firstId(cleaner.getRequests().get(0)));
        assertProgress(0, 5000, 10000, 10000, ItemCleanStatus.NOT_CLEANED);
        assertProgress(1, 10000, 12000, 12000, ItemCleanStatus.CLEANED);
    }

    /**
     * 第二段删除失败时应保留第一段检查点，并以累计五千行记录失败。
     */
    @Test
    public void cleanShouldKeepCommittedProgressWhenLaterChunkFails() {
        RecordingCleaner cleaner = new RecordingCleaner();
        cleaner.setFailureCall(2);
        cleaner.setFailContinuously(true);
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        ItemControl item = createItem(12000, 0, 0);

        ObjectCleanResult result = executor.clean(item);

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(7, cleaner.getRequests().size());
        Assert.assertEquals(1, progressRecords.size());
        assertProgress(0, 0, 5000, 5000, ItemCleanStatus.NOT_CLEANED);
        verify(controlService).updateItemCleanResult(item.getId(), 5000,
                ItemCleanStatus.FAILED, "模拟第二段失败");
    }

    /**
     * 分段首次删除失败时应在事务回滚后原地重试，成功后继续推进检查点。
     */
    @Test
    public void cleanShouldRetryCurrentChunkOnceAfterTransientFailure() {
        RecordingCleaner cleaner = new RecordingCleaner();
        cleaner.setFailureCall(2);
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);

        ObjectCleanResult result = executor.clean(createItem(6000, 0, 0));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(6000, result.getCleanCount());
        Assert.assertEquals(3, cleaner.getRequests().size());
        assertProgress(0, 0, 5000, 5000, ItemCleanStatus.NOT_CLEANED);
        assertProgress(1, 5000, 6000, 6000, ItemCleanStatus.CLEANED);
    }

    /**
     * 共享对象即使实际删除数小于输入数，也应按成功处理的输入范围推进检查点。
     */
    @Test
    public void cleanShouldSeparateProcessedOffsetFromSharedDeleteCount() {
        RecordingCleaner cleaner = new RecordingCleaner();
        cleaner.setFixedCleanCount(1);
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);

        ObjectCleanResult result = executor.clean(createItem(6000, 0, 0));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(2, result.getCleanCount());
        assertProgress(0, 0, 5000, 1, ItemCleanStatus.NOT_CLEANED);
        assertProgress(1, 5000, 6000, 2, ItemCleanStatus.CLEANED);
    }

    /** 属性清理应按filterValues顺序推进offset并累计实际删除行数。 */
    @Test
    public void columnCleanShouldCheckpointFilterValueOrder() {
        PropertyRecordingCleaner cleaner = new PropertyRecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5);

        ObjectCleanResult result = executor.clean(createPropertyItem(12, 120, 0, 0));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals(120, result.getCleanCount());
        Assert.assertEquals(3, cleaner.getRequests().size());
        Assert.assertEquals("1,2,3,4,5", cleaner.getRequests().get(0).getFilterValues());
        assertProgress(0, 0, 5, 50, ItemCleanStatus.NOT_CLEANED);
        assertProgress(1, 5, 10, 100, ItemCleanStatus.NOT_CLEANED);
        assertProgress(2, 10, 12, 120, ItemCleanStatus.CLEANED);
    }

    /** 属性清理恢复时应从filterValues的offset继续。 */
    @Test
    public void columnCleanShouldResumeFromFilterValueOffset() {
        PropertyRecordingCleaner cleaner = new PropertyRecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5);

        ObjectCleanResult result = executor.clean(createPropertyItem(12, 120, 5, 50));

        Assert.assertFalse(result.getFailReason(), result.hasFailure());
        Assert.assertEquals("6", cleaner.getRequests().get(0).getFilterValues().split(",")[0]);
        assertProgress(0, 5, 10, 100, ItemCleanStatus.NOT_CLEANED);
        assertProgress(1, 10, 12, 120, ItemCleanStatus.CLEANED);
    }

    /** 属性清理最后分段累计数量不等于readCount时不得提交最后检查点。 */
    @Test
    public void columnCleanShouldRejectFinalCountMismatch() {
        PropertyRecordingCleaner cleaner = new PropertyRecordingCleaner();
        cleaner.setMismatchLastChunk(true);
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5);
        ItemControl item = createPropertyItem(12, 120, 0, 0);

        ObjectCleanResult result = executor.clean(item);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("属性清理总量不一致"));
        Assert.assertEquals(2, progressRecords.size());
        verify(controlService).updateItemCleanResult(item.getId(), 100,
                ItemCleanStatus.FAILED, result.getFailReason());
    }

    /**
     * 空 ID item 应在单个事务内标记为跳过，不执行实际删除。
     */
    @Test
    public void cleanShouldSkipEmptyItem() {
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);

        ObjectCleanResult result = executor.clean(createItem(0, 0, 0));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(ItemCleanStatus.SKIPPED, result.getCleanStatus());
        Assert.assertEquals(1, cleaner.getRequests().size());
        assertProgress(0, 0, 0, 0, ItemCleanStatus.SKIPPED);
    }

    /**
     * 空 ID item 丢失 Clean owner 时应回滚 SKIPPED，旧 worker 不得再写 Item 失败。
     */
    @Test
    public void cleanEmptyItemShouldRejectStaleOwnerWithoutFailureWriteback() {
        when(controlService.touchBatchHeartbeatByOwner(anyLong(), anyString(), any(Timestamp.class),
                any(BatchStatus.class)))
                .thenReturn(false);
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        ItemControl item = createItem(0, 0, 0);

        ObjectCleanResult result = executor.clean(item, "stale-worker", new Timestamp(1234000L));

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("owner已失效"));
        verify(controlService).touchBatchHeartbeatByOwner(
                200L, "stale-worker", new Timestamp(1234000L), BatchStatus.CLEANING);
        verify(controlService, never()).updateItemCleanResult(anyLong(), anyInt(),
                any(ItemCleanStatus.class), anyString());
    }

    /**
     * 检查点超过 ID 总数时应拒绝清理并记录失败，避免错误跳过业务数据。
     */
    @Test
    public void cleanShouldFailWhenOffsetExceedsObjectIds() {
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        ItemControl item = createItem(2, 3, 1);

        ObjectCleanResult result = executor.clean(item);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("清理进度越界"));
        Assert.assertEquals(1, cleaner.getRequests().size());
        verify(controlService).updateItemCleanResult(item.getId(), 1,
                ItemCleanStatus.FAILED, result.getFailReason());
    }

    /**
     * 检查点条件更新失败时应将当前分段视为失败，由事务执行器回滚业务删除。
     */
    @Test
    public void cleanShouldFailWhenProgressUpdateIsRejected() {
        when(controlService.updateItemCleanProgress(anyLong(), anyInt(), anyInt(), anyInt(),
                any(ItemCleanStatus.class), isNull())).thenReturn(false);
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        ItemControl item = createItem(2, 0, 0);

        ObjectCleanResult result = executor.clean(item);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("CleanProgressUpdateException"));
        verify(controlService).updateItemCleanResult(item.getId(), 0,
                ItemCleanStatus.FAILED, result.getFailReason());
    }

    /** Scheduler 旧 owner 在检查点 CAS 失败后不得无条件覆盖 Item 为 FAILED。 */
    @Test
    public void cleanShouldNotOverwriteItemWhenProgressRejectedAfterOwnerLoss() {
        when(controlService.updateItemCleanProgress(anyLong(), anyInt(), anyInt(), anyInt(),
                any(ItemCleanStatus.class), isNull())).thenReturn(false);
        when(controlService.updateItemCleanResultByOwner(anyLong(), anyLong(), anyString(),
                any(Timestamp.class), any(BatchStatus.class), anyInt(),
                any(ItemCleanStatus.class), anyString())).thenReturn(false);
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor, 5000);
        ItemControl item = createItem(2, 0, 0);
        Timestamp claimTime = new Timestamp(1234000L);

        ObjectCleanResult result = executor.clean(item, "stale-worker", claimTime);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("owner已失效"));
        Assert.assertEquals(ItemCleanStatus.NOT_CLEANED.name(), item.getCleanStatus());
        verify(controlService).updateItemCleanResultByOwner(item.getId(), item.getBatchId(),
                "stale-worker", claimTime, BatchStatus.CLEANING, 0, ItemCleanStatus.FAILED,
                "清理分段执行异常：CleanProgressUpdateException，原因=清理进度更新失败：itemId=100, expectedOffset=0");
        verify(controlService, never()).updateItemCleanResult(anyLong(), anyInt(),
                any(ItemCleanStatus.class), anyString());
    }

    /** 异步入口应按全局 itemId 去重，并在固定容量耗尽时返回 FULL。 */
    @Test
    public void trySubmitShouldDeduplicateItemIdAndReportFullCapacity() throws Exception {
        BlockingCleaner cleaner = new BlockingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor,
                5000, 1, null, 60);
        ItemControl first = createItem(1, 0, 0);
        ItemControl second = createItem(1, 0, 0);
        second.setId(101L);
        second.setTableName("OTHER_TABLE");

        CleanSubmitResult accepted = executor.trySubmit(new ItemCleanCommand(
                first, null, null, BatchStatus.CLEANING));
        Assert.assertTrue(cleaner.awaitStarted());
        CleanSubmitResult duplicate = executor.trySubmit(new ItemCleanCommand(
                first, null, null, BatchStatus.CLEANING));
        CleanSubmitResult full = executor.trySubmit(new ItemCleanCommand(
                second, null, null, BatchStatus.CLEANING));

        Assert.assertEquals(CleanSubmitStatus.ACCEPTED, accepted.getStatus());
        Assert.assertEquals(CleanSubmitStatus.DUPLICATE, duplicate.getStatus());
        Assert.assertSame(accepted.getAttempt(), duplicate.getAttempt());
        Assert.assertEquals(CleanSubmitStatus.FULL, full.getStatus());
        Assert.assertTrue(executor.hasActiveItems(first.getBatchId(), null, null));
        Assert.assertTrue(accepted.getAttempt().isPhysicalActive());

        cleaner.release();
        executor.awaitIdle();
        Assert.assertFalse(executor.hasActiveWork());
        Assert.assertFalse(accepted.getAttempt().isPhysicalActive());
        executor.shutdown();
    }

    /** 异步 Item 到达截止时间后必须取消 Future，但物理槽只能由 Callable finally 释放。 */
    @Test
    public void trySubmitShouldCancelTimedOutAttemptWithoutEarlyPhysicalRelease() throws Exception {
        NonInterruptibleBlockingCleaner cleaner = new NonInterruptibleBlockingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor,
                5000, 1, null, 60);
        setExecutionTimeoutMillis(executor, 50L);
        ItemControl item = createItem(1, 0, 0);
        Timestamp claimTime = new Timestamp(1234000L);

        CleanSubmitResult accepted = executor.trySubmit(new ItemCleanCommand(
                item, "clean-worker", claimTime, BatchStatus.CLEANING));
        Assert.assertTrue(cleaner.awaitStarted());

        verify(controlService, timeout(5000L)).updateItemCleanResultByOwner(
                item.getId(), item.getBatchId(), "clean-worker", claimTime,
                BatchStatus.CLEANING, 0, ItemCleanStatus.FAILED,
                "Item异步清理执行超时");
        Assert.assertTrue("超时必须真实取消Future", accepted.getAttempt().getFuture().isCancelled());
        Assert.assertTrue("Callable未退出前必须保留物理活跃标记", accepted.getAttempt().isPhysicalActive());
        Assert.assertTrue("Callable未退出前必须保留in-flight记录", executor.hasActiveWork());
        Assert.assertEquals(CleanSubmitStatus.DUPLICATE, executor.trySubmit(new ItemCleanCommand(
                item, "clean-worker", claimTime, BatchStatus.CLEANING)).getStatus());

        cleaner.release();
        executor.awaitIdle();
        Assert.assertFalse(executor.hasActiveWork());
        Assert.assertFalse(accepted.getAttempt().isPhysicalActive());
        executor.shutdown();
    }

    /** 排队 Item 尚未进入 Callable 就被 watchdog 取消时，必须恢复去重、表计数和提交容量。 */
    @Test
    public void trySubmitShouldReleaseQueuedAttemptWhenTimeoutCancelsBeforeCallableStarts() throws Exception {
        RecordingCleaner cleaner = new RecordingCleaner();
        ItemCleanExecutor executor = new ItemCleanExecutor(controlService, cleaner, transactionExecutor,
                5000, 1, null, 60);
        setExecutionTimeoutMillis(executor, 50L);
        CountDownLatch workerOccupied = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        getCleanExecutor(executor).execute(new Runnable() {
            /** 占用唯一工作线程，确保待测 Item 只进入队列而不启动 Callable。 */
            @Override
            public void run() {
                workerOccupied.countDown();
                try {
                    releaseWorker.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        Assert.assertTrue(workerOccupied.await(5L, TimeUnit.SECONDS));
        ItemControl first = createItem(1, 0, 0);
        Timestamp claimTime = new Timestamp(1234000L);

        CleanSubmitResult accepted = executor.trySubmit(new ItemCleanCommand(
                first, "clean-worker", claimTime, BatchStatus.CLEANING));

        verify(controlService, timeout(5000L)).updateItemCleanResultByOwner(
                first.getId(), first.getBatchId(), "clean-worker", claimTime,
                BatchStatus.CLEANING, 0, ItemCleanStatus.FAILED,
                "Item异步清理执行超时");
        Assert.assertTrue("排队Future必须被取消", accepted.getAttempt().getFuture().isCancelled());
        Assert.assertFalse("排队取消没有物理执行", accepted.getAttempt().isPhysicalActive());
        Assert.assertFalse("未启动的已取消Future不得保留in-flight记录", executor.hasActiveWork());
        Assert.assertFalse(executor.hasActiveItems(first.getBatchId(), "clean-worker", claimTime));

        setExecutionTimeoutMillis(executor, 5000L);
        ItemControl second = createItem(1, 0, 0);
        second.setId(101L);
        CleanSubmitResult resubmitted = executor.trySubmit(new ItemCleanCommand(
                second, "clean-worker", claimTime, BatchStatus.CLEANING));
        Assert.assertEquals("表计数和提交容量必须恢复", CleanSubmitStatus.ACCEPTED,
                resubmitted.getStatus());

        releaseWorker.countDown();
        executor.awaitIdle();
        Assert.assertFalse(executor.hasActiveWork());
        executor.shutdown();
    }

    /** 测试内缩短异步执行超时，避免修改分钟级生产配置语义。 */
    private void setExecutionTimeoutMillis(ItemCleanExecutor executor, long timeoutMillis) throws Exception {
        Field timeoutField = ItemCleanExecutor.class.getDeclaredField("executionTimeoutMillis");
        timeoutField.setAccessible(true);
        timeoutField.setLong(executor, timeoutMillis);
    }

    /** 获取内部工作线程池，仅用于稳定构造 Callable 尚未开始的排队场景。 */
    private ThreadPoolExecutor getCleanExecutor(ItemCleanExecutor executor) throws Exception {
        Field executorField = ItemCleanExecutor.class.getDeclaredField("cleanExecutor");
        executorField.setAccessible(true);
        return (ThreadPoolExecutor) executorField.get(executor);
    }

    /**
     * 校验指定位置的进度记录。
     */
    private void assertProgress(int index, int expectedOffset, int cleanOffset,
            int cleanCount, ItemCleanStatus status) {
        ProgressRecord record = progressRecords.get(index);
        Assert.assertEquals(expectedOffset, record.getExpectedOffset());
        Assert.assertEquals(cleanOffset, record.getCleanOffset());
        Assert.assertEquals(cleanCount, record.getCleanCount());
        Assert.assertEquals(status, record.getStatus());
    }

    /**
     * 创建指定数量和恢复进度的 item。
     */
    private ItemControl createItem(int idCount, int cleanOffset, int cleanCount) {
        List<Long> ids = new ArrayList<Long>(idCount);
        for (long id = 1L; id <= idCount; id++) {
            ids.add(id);
        }
        ItemControl item = new ItemControl();
        item.setId(100L);
        item.setBatchId(200L);
        item.setObjectType("OrderHeader");
        item.setTableName("ORDER_HEADER");
        item.setObjectIds(new RootIdsCodec().encode(ids));
        item.setCleanOffset(cleanOffset);
        item.setCleanCount(cleanCount);
        item.setCleanStatus(ItemCleanStatus.NOT_CLEANED.name());
        return item;
    }

    /** 创建按属性范围清理的测试Item。 */
    private ItemControl createPropertyItem(int filterValueCount, int readCount,
            int cleanOffset, int cleanCount) {
        List<Long> filterValues = new ArrayList<Long>(filterValueCount);
        for (long value = 1L; value <= filterValueCount; value++) {
            filterValues.add(value);
        }
        ItemControl item = createItem(readCount, cleanOffset, cleanCount);
        item.setObjectType("OrderTask");
        item.setTableName("ORDER_TASK");
        item.setFilterColumn("OBJECT_ID");
        item.setFilterValues(new RootIdsCodec().encode(filterValues));
        item.setReadCount(readCount);
        return item;
    }

    /**
     * 获取请求中的首个 ID。
     */
    private String firstId(ObjectCleanRequest request) {
        return request.getObjectIds().split(",")[0];
    }

    /**
     * 可配置失败位置和实际删除数的清理器。
     *
     * @author by AI.Coding
     * @date 2026-07-12
     */
    private static class RecordingCleaner implements ObjectCleaner {
        /** 清理请求记录。 */
        private final List<ObjectCleanRequest> requests = new ArrayList<ObjectCleanRequest>();
        /** 指定失败调用序号。 */
        private int failureCall;
        /** 是否从指定调用开始持续失败。 */
        private boolean failContinuously;
        /** 固定实际删除数，负数表示按输入数量。 */
        private int fixedCleanCount = -1;

        /** {@inheritDoc} */
        @Override
        public ObjectCleanResult clean(ObjectCleanRequest request) {
            requests.add(request);
            if (requests.size() == failureCall
                    || (failContinuously && failureCall > 0 && requests.size() >= failureCall)) {
                return ObjectCleanResult.retryableFailure("模拟第二段失败");
            }
            ItemControl item = request.getItem();
            List<Long> values = new RootIdsCodec().decode(item.getObjectIds());
            int offset = item.getCleanOffset();
            if (offset > values.size()) {
                return ObjectCleanResult.failed("清理进度越界");
            }
            if (values.isEmpty()) {
                item.setCleanStatus(ItemCleanStatus.SKIPPED.name());
                return ObjectCleanResult.skipped();
            }
            int nextOffset = Math.min(offset + request.getTransactionSize(), values.size());
            List<Long> chunk = values.subList(offset, nextOffset);
            request.setObjectIds(new RootIdsCodec().encode(chunk));
            int currentCleanCount = fixedCleanCount < 0 ? chunk.size() : fixedCleanCount;
            item.setCleanOffset(nextOffset);
            item.setCleanCount(item.getCleanCount() + currentCleanCount);
            item.setCleanStatus(nextOffset == values.size()
                    ? ItemCleanStatus.CLEANED.name() : ItemCleanStatus.NOT_CLEANED.name());
            return ObjectCleanResult.cleaned(currentCleanCount);
        }

        /** 设置指定失败调用序号。 */
        private void setFailureCall(int failureCall) { this.failureCall = failureCall; }
        /** 设置是否从指定调用开始持续失败。 */
        private void setFailContinuously(boolean failContinuously) { this.failContinuously = failContinuously; }
        /** 设置固定实际删除数。 */
        private void setFixedCleanCount(int fixedCleanCount) { this.fixedCleanCount = fixedCleanCount; }
        /** 获取清理请求记录。 */
        private List<ObjectCleanRequest> getRequests() { return requests; }
    }

    /** 按过滤值数量模拟一对多删除的清理器。 */
    private static class PropertyRecordingCleaner implements ObjectCleaner {
        private final List<ObjectCleanRequest> requests = new ArrayList<ObjectCleanRequest>();
        private boolean mismatchLastChunk;

        @Override
        public ObjectCleanResult clean(ObjectCleanRequest request) {
            requests.add(request);
            ItemControl item = request.getItem();
            List<Long> values = new RootIdsCodec().decode(item.getFilterValues());
            int offset = item.getCleanOffset();
            int nextOffset = Math.min(offset + request.getTransactionSize(), values.size());
            List<Long> chunk = values.subList(offset, nextOffset);
            request.setFilterValues(new RootIdsCodec().encode(chunk));
            int cleanCount = chunk.size() * 10;
            if (mismatchLastChunk && nextOffset == values.size()) {
                return ObjectCleanResult.retryableFailure("OrderTask属性清理总量不一致");
            }
            item.setCleanOffset(nextOffset);
            item.setCleanCount(item.getCleanCount() + cleanCount);
            item.setCleanStatus(nextOffset == values.size()
                    ? ItemCleanStatus.CLEANED.name() : ItemCleanStatus.NOT_CLEANED.name());
            return ObjectCleanResult.cleaned(cleanCount);
        }

        private void setMismatchLastChunk(boolean mismatchLastChunk) {
            this.mismatchLastChunk = mismatchLastChunk;
        }

        private List<ObjectCleanRequest> getRequests() { return requests; }
    }

    /** 阻塞单个分段的清理器，用于稳定验证异步容量和物理退出语义。 */
    private static class BlockingCleaner extends RecordingCleaner {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        /** 阻塞到测试释放后再执行正常分段推进。 */
        @Override
        public ObjectCleanResult clean(ObjectCleanRequest request) {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ObjectCleanResult.failed("测试清理被中断");
            }
            return super.clean(request);
        }

        /** 等待物理线程进入 Cleaner。 */
        private boolean awaitStarted() throws InterruptedException {
            return started.await(5, TimeUnit.SECONDS);
        }

        /** 释放阻塞的物理清理线程。 */
        private void release() { release.countDown(); }
    }

    /** 忽略中断并等待显式释放，用于区分 Future 取消和 Callable 物理退出。 */
    private static class NonInterruptibleBlockingCleaner extends RecordingCleaner {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        /** 即使收到超时中断也继续占用物理线程，直到测试显式释放。 */
        @Override
        public ObjectCleanResult clean(ObjectCleanRequest request) {
            started.countDown();
            boolean released = false;
            while (!released) {
                try {
                    released = release.await(100L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    // 测试故意忽略取消中断，验证执行器不会提前释放物理槽。
                }
            }
            return ObjectCleanResult.failed("测试清理在超时后退出");
        }

        /** 等待物理线程进入 Cleaner。 */
        private boolean awaitStarted() throws InterruptedException {
            return started.await(5, TimeUnit.SECONDS);
        }

        /** 允许 Callable 真正退出。 */
        private void release() { release.countDown(); }
    }

    /**
     * 清理进度调用记录。
     *
     * @author by AI.Coding
     * @date 2026-07-12
     */
    private static class ProgressRecord {
        /** 更新前进度。 */
        private final int expectedOffset;
        /** 更新后进度。 */
        private final int cleanOffset;
        /** 累计删除数量。 */
        private final int cleanCount;
        /** 清理状态。 */
        private final ItemCleanStatus status;

        /** 创建清理进度调用记录。 */
        private ProgressRecord(int expectedOffset, int cleanOffset,
                int cleanCount, ItemCleanStatus status) {
            this.expectedOffset = expectedOffset;
            this.cleanOffset = cleanOffset;
            this.cleanCount = cleanCount;
            this.status = status;
        }

        /** 获取更新前进度。 */
        private int getExpectedOffset() { return expectedOffset; }
        /** 获取更新后进度。 */
        private int getCleanOffset() { return cleanOffset; }
        /** 获取累计删除数量。 */
        private int getCleanCount() { return cleanCount; }
        /** 获取清理状态。 */
        private ItemCleanStatus getStatus() { return status; }
    }
}
