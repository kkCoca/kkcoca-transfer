package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import io.kkcoca.transfer.stage.clean.ObjectCleanResult;
import io.kkcoca.transfer.stage.sync.SyncReadRequest;
import io.kkcoca.transfer.stage.sync.SyncReadResult;
import io.kkcoca.transfer.stage.sync.SyncReader;
import io.kkcoca.transfer.stage.sync.SyncRequest;
import io.kkcoca.transfer.stage.sync.SyncResult;
import io.kkcoca.transfer.stage.sync.SyncWriteRequest;
import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import io.kkcoca.transfer.stage.sync.SyncWriter;
import io.kkcoca.transfer.stage.sync.transaction.SyncTransactionExecutor;
import io.kkcoca.transfer.stage.verify.Verifier;
import io.kkcoca.transfer.stage.verify.VerifyResult;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class BatchExecutorTest {

    private static final TransferObjectDefinition<RootEntity> ROOT =
            TransferObjectDefinition.of("Root", "T_ROOT", RootEntity.class);

    private RecordingReader reader;
    private BatchExecutor batchExecutor;
    private ControlService controlService;
    private SyncWriter writer;
    private SyncWriteRequest writerRequest;

    @BeforeEach
    void setUp() {
        reader = new RecordingReader();
        controlService = mock(ControlService.class);
        AtomicLong itemIds = new AtomicLong(1L);
        when(controlService.createItem(any(ItemControl.class)))
                .thenAnswer(invocation -> itemIds.getAndIncrement());
        writer = request -> {
            writerRequest = request;
            return SyncWriteResult.success(request.getRecords().size());
        };
        batchExecutor = new BatchExecutor(controlService, null, null, null,
                null,
                new TransferInstanceRegistry(Collections.singletonList(instance())),
                new RootIdsCodec(), reader, writer);
    }

    @Test
    void shouldResolveTransferInstanceAndExecuteStableRootRange() {
        SyncResult result = batchExecutor.transfer(batch("root-transfer", "Root", "3,1,3"));

        assertFalse(result.hasFailure(), result.getFailReason());
        assertEquals("ID", reader.request.getFilterColumn());
        assertEquals(new LinkedHashSet<Object>(Arrays.<Object>asList(3L, 1L)),
                reader.request.getValues());
        assertEquals(Long.valueOf(1001L), reader.request.getTaskId());
        assertEquals(Long.valueOf(2001L), reader.request.getBatchId());
        assertEquals(Long.valueOf(1001L), writerRequest.getSyncRequest().getTaskId());
        assertEquals(Long.valueOf(2001L), writerRequest.getSyncRequest().getBatchId());
    }

    @Test
    void shouldRejectUnknownTransferInstance() {
        SyncResult result = batchExecutor.transfer(batch("unknown", "Root", "1"));

        assertTrue(result.hasFailure());
        assertTrue(result.getFailReason().contains("未找到匹配的转储定义"));
        assertEquals(0, reader.readCount);
    }

    @Test
    void shouldRejectMismatchedRootObjectType() {
        SyncResult result = batchExecutor.transfer(batch("root-transfer", "Other", "1"));

        assertTrue(result.hasFailure());
        assertTrue(result.getFailReason().contains("根对象类型与转储定义不一致"));
        assertEquals(0, reader.readCount);
    }

    @Test
    void shouldRejectEmptyOrInvalidRootIds() {
        SyncResult empty = batchExecutor.transfer(batch("root-transfer", "Root", ""));
        SyncResult invalid = batchExecutor.transfer(batch("root-transfer", "Root", "1,invalid"));

        assertTrue(empty.hasFailure());
        assertTrue(empty.getFailReason().contains("根对象ID不能为空"));
        assertTrue(invalid.hasFailure());
        assertTrue(invalid.getFailReason().contains("根对象ID解析失败"));
        assertEquals(0, reader.readCount);
    }

    @Test
    void shouldRecordSyncFailureAfterTransactionRollback() {
        SyncTransactionExecutor transactionExecutor = mock(SyncTransactionExecutor.class);
        when(transactionExecutor.execute(any(Supplier.class))).thenAnswer(invocation ->
                ((Supplier<?>) invocation.getArgument(0)).get());
        BatchExecutor failingExecutor = new BatchExecutor(
                controlService, null, transactionExecutor, null, null,
                new TransferInstanceRegistry(Collections.<TransferInstance<?>>emptyList()),
                new RootIdsCodec(), reader, writer);
        Timestamp claimTime = new Timestamp(1000L);
        BatchControl batch = batch("unknown", "Root", "1");
        batch.setStatus(BatchStatus.RUNNING.name());
        batch.setWorkerId("worker-1");
        batch.setClaimTime(claimTime);
        when(controlService.getBatch(batch.getId())).thenReturn(batch);
        when(controlService.updateBatchStatusByOwner(eq(batch.getId()), eq("worker-1"),
                eq(claimTime), eq(BatchStatus.RUNNING), eq(BatchStatus.FAILED),
                eq(FailStage.SYNC), any(String.class))).thenReturn(true);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> failingExecutor.executeClaimedBatch(batch, "worker-1", claimTime));

        assertTrue(failure.getMessage().contains("未找到匹配的转储定义"));
        verify(controlService).updateBatchStatusByOwner(eq(batch.getId()), eq("worker-1"),
                eq(claimTime), eq(BatchStatus.RUNNING), eq(BatchStatus.FAILED),
                eq(FailStage.SYNC), eq(failure.getMessage()));
    }

    /** 线程池拒绝提交时必须按原 owner 标记明确技术失败，且不阻塞本轮后续 Batch。 */
    @Test
    void shouldMarkRunningBatchFailedWhenSubmissionRejected() {
        java.util.concurrent.ExecutorService rejectingExecutor = new AbstractExecutorService() {
            /** {@inheritDoc} */
            @Override public void shutdown() { }
            /** {@inheritDoc} */
            @Override public java.util.List<Runnable> shutdownNow() { return Collections.emptyList(); }
            /** {@inheritDoc} */
            @Override public boolean isShutdown() { return false; }
            /** {@inheritDoc} */
            @Override public boolean isTerminated() { return false; }
            /** {@inheritDoc} */
            @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return false; }
            /** 始终拒绝 Batch 提交。 */
            @Override public void execute(Runnable command) {
                throw new java.util.concurrent.RejectedExecutionException("queue-full");
            }
        };
        BatchExecutor rejectingBatchExecutor = new BatchExecutor(controlService, null, null,
                null, null, null, null, null, null, rejectingExecutor, 60);
        BatchControl first = runningBatch(2001L, "worker-1", 1000L);
        BatchControl second = runningBatch(2002L, "worker-1", 1001L);
        when(controlService.updateBatchStatusByOwner(any(Long.class), eq("worker-1"),
                any(Timestamp.class), eq(BatchStatus.RUNNING), eq(BatchStatus.FAILED),
                eq(FailStage.SYNC), any(String.class))).thenReturn(true);

        rejectingBatchExecutor.execute(Arrays.asList(first, second), "worker-1");

        verify(controlService).updateBatchStatusByOwner(eq(2001L), eq("worker-1"),
                eq(first.getClaimTime()), eq(BatchStatus.RUNNING), eq(BatchStatus.FAILED),
                eq(FailStage.SYNC), eq("批次执行提交失败：RejectedExecutionException"));
        verify(controlService).updateBatchStatusByOwner(eq(2002L), eq("worker-1"),
                eq(second.getClaimTime()), eq(BatchStatus.RUNNING), eq(BatchStatus.FAILED),
                eq(FailStage.SYNC), eq("批次执行提交失败：RejectedExecutionException"));
        assertFalse(rejectingBatchExecutor.hasActiveWork());
        assertTrue(rejectingBatchExecutor.awaitIdle(10L, TimeUnit.MILLISECONDS));
    }

    /** Verify 阶段超时必须按原 owner 从 SYNC_DONE 标记 VERIFY 失败，并等待 Callable 真正退出。 */
    @Test
    void shouldFenceTimedOutVerifyAttemptWithoutEarlyPhysicalRelease() throws Exception {
        NonInterruptibleBlocker blocker = new NonInterruptibleBlocker();
        Verifier verifier = batchId -> {
            blocker.block();
            return VerifyResult.success();
        };
        BatchControl batch = runningBatch(2101L, "worker-verify",
                System.currentTimeMillis() - TimeUnit.SECONDS.toMillis(59L));
        batch.setStatus(BatchStatus.SYNC_DONE.name());
        when(controlService.getBatch(batch.getId())).thenReturn(batch);
        when(controlService.updateBatchStatusByOwner(batch.getId(), "worker-verify", batch.getClaimTime(),
                BatchStatus.SYNC_DONE, BatchStatus.FAILED, FailStage.VERIFY,
                "批次执行超时")).thenReturn(true);
        BatchExecutor executor = new BatchExecutor(controlService, verifier, null, null,
                null, null, null, null, null, 1, 1);

        executor.execute(Collections.singletonList(batch), "worker-verify");

        assertTrue(blocker.awaitStarted());
        verify(controlService).updateBatchStatusByOwner(batch.getId(), "worker-verify", batch.getClaimTime(),
                BatchStatus.SYNC_DONE, BatchStatus.FAILED, FailStage.VERIFY,
                "批次执行超时");
        assertTrue(executor.hasActiveWork(), "Callable未退出前必须保留Batch执行记录");
        assertFalse(executor.awaitIdle(20L, TimeUnit.MILLISECONDS));

        blocker.release();
        assertTrue(executor.awaitIdle(5L, TimeUnit.SECONDS));
        executor.shutdown();
    }

    /** 排队 Batch 尚未进入 Callable 就被 watchdog 取消时，必须立即闭环本机 attempt。 */
    @Test
    void shouldReleaseQueuedAttemptWhenTimeoutCancelsBeforeCallableStarts() throws Exception {
        CountDownLatch workerOccupied = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        ExecutorService singleThreadExecutor = Executors.newSingleThreadExecutor();
        singleThreadExecutor.submit(() -> {
            workerOccupied.countDown();
            try {
                releaseWorker.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(workerOccupied.await(5L, TimeUnit.SECONDS));
        Verifier queuedVerifier = mock(Verifier.class);
        BatchControl batch = runningBatch(2151L, "worker-queued",
                System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(2L));
        batch.setStatus(BatchStatus.SYNC_DONE.name());
        when(controlService.getBatch(batch.getId())).thenReturn(batch);
        when(controlService.updateBatchStatusByOwner(batch.getId(), "worker-queued", batch.getClaimTime(),
                BatchStatus.SYNC_DONE, BatchStatus.FAILED, FailStage.VERIFY,
                "批次执行超时")).thenReturn(true);
        BatchExecutor executor = new BatchExecutor(controlService, queuedVerifier, null, null,
                null, null, null, null, null, singleThreadExecutor, 1);

        executor.execute(Collections.singletonList(batch), "worker-queued");

        verify(queuedVerifier, never()).verify(batch.getId());
        verify(controlService).updateBatchStatusByOwner(batch.getId(), "worker-queued", batch.getClaimTime(),
                BatchStatus.SYNC_DONE, BatchStatus.FAILED, FailStage.VERIFY,
                "批次执行超时");
        assertFalse(executor.hasActiveWork(), "未启动的已取消Future不得永久占用attempt");
        assertTrue(executor.awaitIdle(100L, TimeUnit.MILLISECONDS));

        releaseWorker.countDown();
        executor.shutdown();
    }

    /** Inline Cleaner 超时必须按原 owner 从 CLEANING 标记 INLINE_CLEAN 失败。 */
    @Test
    void shouldFenceTimedOutInlineCleanAttemptAtCleaningCheckpoint() throws Exception {
        NonInterruptibleBlocker blocker = new NonInterruptibleBlocker();
        ItemCleanExecutor itemCleanExecutor = mock(ItemCleanExecutor.class);
        CleanModeResolver cleanModeResolver = mock(CleanModeResolver.class);
        ItemControl item = new ItemControl();
        item.setId(3101L);
        item.setBatchId(2201L);
        item.setObjectType("InlineObject");
        item.setCleanStatus(ItemCleanStatus.NOT_CLEANED.name());
        BatchControl batch = runningBatch(2201L, "worker-clean",
                System.currentTimeMillis() - TimeUnit.SECONDS.toMillis(59L));
        batch.setStatus(BatchStatus.CLEANING.name());
        when(controlService.getBatch(batch.getId())).thenReturn(batch);
        when(controlService.listItems(batch.getId())).thenReturn(Collections.singletonList(item));
        when(cleanModeResolver.isInline("InlineObject")).thenReturn(true);
        when(itemCleanExecutor.clean(item, "worker-clean", batch.getClaimTime(), BatchStatus.CLEANING))
                .thenAnswer(invocation -> {
                    blocker.block();
                    return ObjectCleanResult.cleaned(1);
                });
        when(controlService.updateBatchStatusByOwner(batch.getId(), "worker-clean", batch.getClaimTime(),
                BatchStatus.CLEANING, BatchStatus.FAILED, FailStage.INLINE_CLEAN,
                "批次执行超时")).thenReturn(true);
        BatchExecutor executor = new BatchExecutor(controlService, null, null, itemCleanExecutor,
                cleanModeResolver, null, null, null, null, 1, 1);

        executor.execute(Collections.singletonList(batch), "worker-clean");

        assertTrue(blocker.awaitStarted());
        verify(controlService).updateBatchStatusByOwner(batch.getId(), "worker-clean", batch.getClaimTime(),
                BatchStatus.CLEANING, BatchStatus.FAILED, FailStage.INLINE_CLEAN,
                "批次执行超时");
        assertTrue(executor.hasActiveWork());

        blocker.release();
        assertTrue(executor.awaitIdle(5L, TimeUnit.SECONDS));
        executor.shutdown();
    }

    /** 最终状态更新超时必须允许从 CLEAN_DONE 按 STATUS_UPDATE 失败语义 fencing。 */
    @Test
    void shouldFenceTimedOutFinalStatusUpdateAtCleanDoneCheckpoint() throws Exception {
        NonInterruptibleBlocker blocker = new NonInterruptibleBlocker();
        BatchControl batch = runningBatch(2301L, "worker-status",
                System.currentTimeMillis() - TimeUnit.SECONDS.toMillis(59L));
        batch.setStatus(BatchStatus.CLEAN_DONE.name());
        when(controlService.getBatch(batch.getId())).thenReturn(batch);
        when(controlService.updateBatchStatusByOwner(batch.getId(), "worker-status", batch.getClaimTime(),
                BatchStatus.CLEAN_DONE, BatchStatus.DONE, null, null)).thenAnswer(invocation -> {
                    blocker.block();
                    return true;
                });
        when(controlService.updateBatchStatusByOwner(batch.getId(), "worker-status", batch.getClaimTime(),
                BatchStatus.CLEAN_DONE, BatchStatus.FAILED, FailStage.STATUS_UPDATE,
                "批次执行超时")).thenReturn(true);
        BatchExecutor executor = new BatchExecutor(controlService, null, null, null,
                null, null, null, null, null, 1, 1);

        executor.execute(Collections.singletonList(batch), "worker-status");

        assertTrue(blocker.awaitStarted());
        verify(controlService).updateBatchStatusByOwner(batch.getId(), "worker-status", batch.getClaimTime(),
                BatchStatus.CLEAN_DONE, BatchStatus.FAILED, FailStage.STATUS_UPDATE,
                "批次执行超时");
        assertTrue(executor.hasActiveWork());

        blocker.release();
        assertTrue(executor.awaitIdle(5L, TimeUnit.SECONDS));
        executor.shutdown();
    }

    /** 创建带原 owner 的 RUNNING Batch。 */
    private BatchControl runningBatch(Long batchId, String workerId, long claimMillis) {
        BatchControl batch = batch("root-transfer", "Root", "1");
        batch.setId(batchId);
        batch.setStatus(BatchStatus.RUNNING.name());
        batch.setWorkerId(workerId);
        batch.setClaimTime(new Timestamp(claimMillis));
        return batch;
    }

    private TransferInstance<RootEntity> instance() {
        return new TransferInstance<RootEntity>() {
            private final TransferObjectRelation<RootEntity, Void> root = relation(ROOT);

            @Override public String key() { return "root-transfer"; }
            @Override public TransferObjectDefinition<RootEntity> rootDefinition() { return ROOT; }
            @Override public TransferObjectRelation<RootEntity, Void> definitionRelation() { return root; }
        };
    }

    private BatchControl batch(String module, String rootObjectType, String rootIds) {
        BatchControl batch = new BatchControl();
        batch.setId(2001L);
        batch.setTaskId(1001L);
        batch.setModule(module);
        batch.setRootObjectType(rootObjectType);
        batch.setRootIds(rootIds);
        return batch;
    }

    private static final class RecordingReader implements SyncReader {
        private SyncRequest request;
        private int readCount;

        @Override
        public SyncReadResult read(SyncReadRequest request) {
            this.request = request.getSyncRequest();
            readCount++;
            RootEntity entity = new RootEntity();
            entity.setId(1L);
            return SyncReadResult.success(
                    Collections.singletonList(entity), Collections.singletonList(1L));
        }
    }

    /** 忽略取消中断的测试阻塞器，用于稳定观察物理执行记录。 */
    private static final class NonInterruptibleBlocker {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        /** 阻塞到显式释放，期间故意忽略 Future.cancel(true) 的中断。 */
        private void block() {
            started.countDown();
            boolean released = false;
            while (!released) {
                try {
                    released = release.await(100L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {
                    // 测试需要证明取消 Future 不等于 Callable 已物理退出。
                }
            }
        }

        /** 等待 Callable 进入目标阶段。 */
        private boolean awaitStarted() throws InterruptedException {
            return started.await(5L, TimeUnit.SECONDS);
        }

        /** 允许 Callable 完成 finally。 */
        private void release() { release.countDown(); }
    }

    private static final class RootEntity extends TransferRecord {
    }
}
