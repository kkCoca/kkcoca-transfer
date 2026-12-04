package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import io.kkcoca.transfer.stage.clean.ObjectCleanResult;
import io.kkcoca.transfer.stage.sync.SyncReadResult;
import io.kkcoca.transfer.stage.sync.SyncReader;
import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import io.kkcoca.transfer.stage.sync.SyncWriter;
import io.kkcoca.transfer.stage.sync.transaction.SyncTransactionExecutor;
import io.kkcoca.transfer.stage.verify.Verifier;
import io.kkcoca.transfer.stage.verify.VerifyResult;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 通用批次入口完整阶段闭环验证。 */
class BatchExecutorLifecycleTest {

    private static final TransferObjectDefinition ROOT =
            TransferObjectDefinition.of("Root", "T_ROOT", RootEntity.class);

    @Test
    void shouldCompleteSyncVerifySkippedCleanAndDone() {
        Ledger ledger = new Ledger();
        BatchExecutor executor = executor(ledger, successReader(), batchId -> {
            for (ItemControl item : ledger.items) {
                item.setVerifyStatus(ItemVerifyStatus.PASSED.name());
            }
            return VerifyResult.success();
        });

        executor.executeClaimedBatch(ledger.batch, "worker-1", ledger.claimTime);

        assertEquals(BatchStatus.DONE.name(), ledger.batch.getStatus());
        assertEquals(4, ledger.transitions.size());
        assertEquals(BatchStatus.SYNC_DONE, ledger.transitions.get(0));
        assertEquals(BatchStatus.VERIFY_DONE, ledger.transitions.get(1));
        assertEquals(BatchStatus.CLEAN_DONE, ledger.transitions.get(2));
        assertEquals(BatchStatus.DONE, ledger.transitions.get(3));
        assertEquals(1, ledger.items.size());
        assertEquals(ItemVerifyStatus.PASSED.name(), ledger.items.get(0).getVerifyStatus());
        assertEquals(ItemCleanStatus.SKIPPED.name(), ledger.items.get(0).getCleanStatus());
    }

    @Test
    void shouldRecordSyncFailureAndStopBeforeVerify() {
        Ledger ledger = new Ledger();
        Verifier verifier = mock(Verifier.class);
        BatchExecutor executor = executor(ledger,
                request -> SyncReadResult.failure("root read failed"), verifier);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> executor.executeClaimedBatch(ledger.batch, "worker-1", ledger.claimTime));

        assertTrue(failure.getMessage().contains("root read failed"));
        assertEquals(BatchStatus.FAILED.name(), ledger.batch.getStatus());
        assertEquals(FailStage.SYNC.name(), ledger.batch.getFailStage());
        assertEquals(1, ledger.items.size());
        verify(verifier, never()).verify(any(Long.class));
    }

    @Test
    void shouldRecordVerifyFailureAtPersistedSyncDoneCheckpoint() {
        Ledger ledger = new Ledger();
        BatchExecutor executor = executor(ledger, successReader(),
                batchId -> VerifyResult.failure("business verify failed"));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> executor.executeClaimedBatch(ledger.batch, "worker-1", ledger.claimTime));

        assertTrue(failure.getMessage().contains("business verify failed"));
        assertEquals(BatchStatus.FAILED.name(), ledger.batch.getStatus());
        assertEquals(FailStage.VERIFY.name(), ledger.batch.getFailStage());
        assertEquals("business verify failed", ledger.batch.getFailReason());
    }

    @Test
    void shouldRecordVerifierExceptionAtPersistedSyncDoneCheckpoint() {
        Ledger ledger = new Ledger();
        BatchExecutor executor = executor(ledger, successReader(), batchId -> {
            throw new IllegalStateException("verifier crashed");
        });

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> executor.executeClaimedBatch(ledger.batch, "worker-1", ledger.claimTime));

        assertEquals("verifier crashed", failure.getMessage());
        assertEquals(BatchStatus.FAILED.name(), ledger.batch.getStatus());
        assertEquals(FailStage.VERIFY.name(), ledger.batch.getFailStage());
        assertEquals("verifier crashed", ledger.batch.getFailReason());
    }

    @Test
    void shouldCompleteInlineCleanWhenEnabled() {
        Ledger ledger = new Ledger();
        ItemCleanExecutor itemCleanExecutor = mock(ItemCleanExecutor.class);
        CleanModeResolver cleanModeResolver = mock(CleanModeResolver.class);
        when(cleanModeResolver.isInline(ROOT.getObjectType())).thenReturn(true);
        when(itemCleanExecutor.clean(any(ItemControl.class), any(String.class),
                any(Timestamp.class), any(BatchStatus.class))).thenAnswer(invocation -> {
                    ItemControl item = invocation.getArgument(0);
                    item.setCleanCount(1);
                    item.setCleanStatus(ItemCleanStatus.CLEANED.name());
                    return ObjectCleanResult.cleaned(1);
                });
        BatchExecutor executor = executor(ledger, successReader(),
                batchId -> {
                    ledger.items.forEach(item -> item.setVerifyStatus(ItemVerifyStatus.PASSED.name()));
                    return VerifyResult.success();
                }, itemCleanExecutor, cleanModeResolver, true);

        executor.executeClaimedBatch(ledger.batch, "worker-1", ledger.claimTime);

        assertEquals(BatchStatus.DONE.name(), ledger.batch.getStatus());
        assertEquals(5, ledger.transitions.size());
        assertEquals(BatchStatus.SYNC_DONE, ledger.transitions.get(0));
        assertEquals(BatchStatus.VERIFY_DONE, ledger.transitions.get(1));
        assertEquals(BatchStatus.CLEANING, ledger.transitions.get(2));
        assertEquals(BatchStatus.CLEAN_DONE, ledger.transitions.get(3));
        assertEquals(BatchStatus.DONE, ledger.transitions.get(4));
        assertEquals(ItemCleanStatus.CLEANED.name(), ledger.items.get(0).getCleanStatus());
        verify(itemCleanExecutor).clean(any(ItemControl.class), any(String.class),
                any(Timestamp.class), org.mockito.ArgumentMatchers.eq(BatchStatus.CLEANING));
    }

    @Test
    void shouldRecordInlineCleanerFailureAtVerifyDoneCheckpoint() {
        Ledger ledger = new Ledger();
        ItemCleanExecutor itemCleanExecutor = mock(ItemCleanExecutor.class);
        CleanModeResolver cleanModeResolver = mock(CleanModeResolver.class);
        when(cleanModeResolver.isInline(ROOT.getObjectType())).thenReturn(true);
        when(itemCleanExecutor.clean(any(ItemControl.class), any(String.class),
                any(Timestamp.class), any(BatchStatus.class)))
                .thenReturn(ObjectCleanResult.failed("clean failed"));
        BatchExecutor executor = executor(ledger, successReader(),
                batchId -> VerifyResult.success(), itemCleanExecutor, cleanModeResolver, true);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> executor.executeClaimedBatch(ledger.batch, "worker-1", ledger.claimTime));

        assertTrue(failure.getMessage().contains("clean failed"));
        assertEquals(BatchStatus.FAILED.name(), ledger.batch.getStatus());
        assertEquals(FailStage.INLINE_CLEAN.name(), ledger.batch.getFailStage());
        assertTrue(ledger.batch.getFailReason().contains("clean failed"));
        assertEquals(BatchStatus.SYNC_DONE, ledger.transitions.get(0));
        assertEquals(BatchStatus.VERIFY_DONE, ledger.transitions.get(1));
        assertEquals(BatchStatus.CLEANING, ledger.transitions.get(2));
    }

    @Test
    void shouldKeepMixedInlineAndScheduledBatchCleaningForSchedulerHandoff() {
        Ledger ledger = new Ledger();
        ItemCleanExecutor itemCleanExecutor = mock(ItemCleanExecutor.class);
        CleanModeResolver cleanModeResolver = mock(CleanModeResolver.class);
        when(cleanModeResolver.isInline(ROOT.getObjectType())).thenReturn(true);
        when(cleanModeResolver.isTableScheduled("ScheduledChild")).thenReturn(true);
        when(itemCleanExecutor.clean(any(ItemControl.class), any(String.class),
                any(Timestamp.class), any(BatchStatus.class))).thenAnswer(invocation -> {
                    ItemControl item = invocation.getArgument(0);
                    item.setCleanStatus(ItemCleanStatus.CLEANED.name());
                    return ObjectCleanResult.cleaned(1);
                });
        BatchExecutor executor = executor(ledger, successReader(), batchId -> {
            ledger.items.forEach(item -> item.setVerifyStatus(ItemVerifyStatus.PASSED.name()));
            ledger.items.add(scheduledItem(ledger.batch.getId()));
            return VerifyResult.success();
        }, itemCleanExecutor, cleanModeResolver, true);

        executor.executeClaimedBatch(ledger.batch, "worker-1", ledger.claimTime);

        assertEquals(BatchStatus.CLEANING.name(), ledger.batch.getStatus());
        assertEquals(3, ledger.transitions.size());
        assertEquals(BatchStatus.SYNC_DONE, ledger.transitions.get(0));
        assertEquals(BatchStatus.VERIFY_DONE, ledger.transitions.get(1));
        assertEquals(BatchStatus.CLEANING, ledger.transitions.get(2));
        assertEquals(ItemCleanStatus.CLEANED.name(), ledger.items.get(0).getCleanStatus());
        assertEquals(ItemCleanStatus.NOT_CLEANED.name(), ledger.items.get(1).getCleanStatus());
        verify(itemCleanExecutor).clean(any(ItemControl.class), any(String.class),
                any(Timestamp.class), org.mockito.ArgumentMatchers.eq(BatchStatus.CLEANING));
    }

    /** 创建由 TaskEngine 后续提交的 Scheduled Clean 测试 Item。 */
    private ItemControl scheduledItem(Long batchId) {
        ItemControl item = new ItemControl();
        item.setId(9001L);
        item.setBatchId(batchId);
        item.setObjectType("ScheduledChild");
        item.setCleanStatus(ItemCleanStatus.NOT_CLEANED.name());
        return item;
    }

    private SyncReader successReader() {
        return request -> {
            RootEntity entity = new RootEntity();
            entity.setId(11L);
            return SyncReadResult.success(Collections.singletonList(entity),
                    Collections.singletonList(11L));
        };
    }

    private BatchExecutor executor(Ledger ledger, SyncReader reader, Verifier verifier) {
        return executor(ledger, reader, verifier, null, null, false);
    }

    private BatchExecutor executor(Ledger ledger, SyncReader reader, Verifier verifier,
            ItemCleanExecutor itemCleanExecutor, CleanModeResolver cleanModeResolver,
            boolean cleanEnabled) {
        SyncWriter writer = request -> SyncWriteResult.success(request.getRecords().size());
        SyncTransactionExecutor transactionExecutor = mock(SyncTransactionExecutor.class);
        when(transactionExecutor.execute(any(Supplier.class))).thenAnswer(invocation ->
                ((Supplier<?>) invocation.getArgument(0)).get());
        return new BatchExecutor(ledger.controlService, verifier,
                transactionExecutor, itemCleanExecutor, cleanModeResolver,
                new TransferInstanceRegistry(Collections.singletonList(instance(cleanEnabled))),
                new RootIdsCodec(), reader, writer);
    }

    private TransferInstance instance(boolean cleanEnabled) {
        return new TransferInstance() {
            private final TransferObjectRelation root = relation(ROOT);

            @Override public String key() { return "root-transfer"; }
            @Override public TransferObjectDefinition rootDefinition() { return ROOT; }
            @Override public TransferObjectRelation definitionRelation() { return root; }
            @Override public boolean cleanEnabled() { return cleanEnabled; }
        };
    }

    private static final class Ledger {
        private final Timestamp claimTime = new Timestamp(1000L);
        private final BatchControl batch = batch();
        private final List<ItemControl> items = new ArrayList<ItemControl>();
        private final List<BatchStatus> transitions = new ArrayList<BatchStatus>();
        private final AtomicLong itemIds = new AtomicLong(1L);
        private final ControlService controlService = controlService();

        private BatchControl batch() {
            BatchControl value = new BatchControl();
            value.setId(2001L);
            value.setTaskId(1001L);
            value.setModule("root-transfer");
            value.setRootObjectType("Root");
            value.setRootIds("11");
            value.setStatus(BatchStatus.RUNNING.name());
            value.setWorkerId("worker-1");
            value.setClaimTime(claimTime);
            return value;
        }

        private ControlService controlService() {
            ControlService service = mock(ControlService.class);
            when(service.getBatch(batch.getId())).thenAnswer(invocation -> batch);
            when(service.createItem(any(ItemControl.class))).thenAnswer(invocation -> {
                ItemControl item = invocation.getArgument(0);
                items.add(item);
                return itemIds.getAndIncrement();
            });
            when(service.listItems(batch.getId())).thenAnswer(invocation -> items);
            when(service.updateItemCleanResult(any(Long.class), any(Integer.class),
                    any(ItemCleanStatus.class), any())).thenAnswer(invocation -> {
                Long itemId = invocation.getArgument(0);
                for (ItemControl item : items) {
                    if (itemId.equals(item.getId())) {
                        item.setCleanCount(invocation.getArgument(1));
                        ItemCleanStatus status = invocation.getArgument(2);
                        item.setCleanStatus(status.name());
                        return true;
                    }
                }
                return false;
            });
            when(service.updateBatchStatusByOwner(any(Long.class), any(String.class),
                    any(Timestamp.class), any(BatchStatus.class), any(BatchStatus.class),
                    any(), any())).thenAnswer(invocation -> {
                BatchStatus from = invocation.getArgument(3);
                BatchStatus to = invocation.getArgument(4);
                if (!from.name().equals(batch.getStatus())) {
                    return false;
                }
                transitions.add(to);
                batch.setStatus(to.name());
                FailStage failStage = invocation.getArgument(5);
                batch.setFailStage(failStage == null ? null : failStage.name());
                batch.setFailReason(invocation.getArgument(6));
                return true;
            });
            return service;
        }
    }

    private static final class RootEntity extends TransferRecord {
    }
}
