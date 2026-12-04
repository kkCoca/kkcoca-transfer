package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.sync.SyncReadRequest;
import io.kkcoca.transfer.stage.sync.SyncReadResult;
import io.kkcoca.transfer.stage.sync.SyncReader;
import io.kkcoca.transfer.stage.sync.SyncResult;
import io.kkcoca.transfer.stage.sync.SyncWriteRequest;
import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import io.kkcoca.transfer.stage.sync.SyncWriter;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicLong;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BatchExecutorRelationBoundaryTest {

    private static final TransferObjectDefinition<RootEntity> ROOT =
            TransferObjectDefinition.of("Root", "T_ROOT", RootEntity.class);
    private static final TransferObjectDefinition<SharedEntity> SHARED =
            TransferObjectDefinition.of("Shared", "T_SHARED", SharedEntity.class)
                    .withDuplicateKeyAsSuccess();

    private SyncReader reader;
    private SyncWriter defaultWriter;
    private SyncWriter duplicateKeyWriter;
    private ControlService controlService;

    @BeforeEach
    void setUp() {
        reader = mock(SyncReader.class);
        defaultWriter = mock(SyncWriter.class);
        duplicateKeyWriter = mock(SyncWriter.class);
        controlService = mock(ControlService.class);
        AtomicLong itemIds = new AtomicLong(1L);
        when(controlService.createItem(any(ItemControl.class)))
                .thenAnswer(invocation -> itemIds.getAndIncrement());
    }

    private SyncWriter routedWriter() {
        return request -> request.getDefinition().isDuplicateKeyAsSuccess()
                ? duplicateKeyWriter.write(request) : defaultWriter.write(request);
    }

    @Test
    void shouldSelectWriterFromObjectDefinition() {
        RootEntity root = root(1L, 101L);
        SharedEntity shared = shared(101L);
        when(reader.read(any(SyncReadRequest.class)))
                .thenReturn(readResult(root), readResult(shared));
        when(defaultWriter.write(any(SyncWriteRequest.class)))
                .thenReturn(SyncWriteResult.success(1));
        when(duplicateKeyWriter.write(any(SyncWriteRequest.class)))
                .thenReturn(SyncWriteResult.success(1));

        SyncResult result = execute(instance(false), "1");

        assertFalse(result.hasFailure(), result.getFailReason());
        ArgumentCaptor<SyncWriteRequest> defaultRequest =
                ArgumentCaptor.forClass(SyncWriteRequest.class);
        ArgumentCaptor<SyncWriteRequest> duplicateRequest =
                ArgumentCaptor.forClass(SyncWriteRequest.class);
        verify(defaultWriter).write(defaultRequest.capture());
        verify(duplicateKeyWriter).write(duplicateRequest.capture());
        assertEquals("Root", defaultRequest.getValue().getDefinition().getObjectType());
        assertEquals("Shared", duplicateRequest.getValue().getDefinition().getObjectType());
    }

    @Test
    void shouldRejectRootRequestThatIsNotLongIdRange() {
        SyncResult result = execute(instance(false), "p-1");

        assertTrue(result.hasFailure());
        assertTrue(result.getFailReason().contains("根对象ID解析失败"));
        verify(reader, never()).read(any(SyncReadRequest.class));
    }

    @Test
    void shouldReturnRelationPathWhenValueResolverFails() {
        RootEntity root = root(1L, 101L);
        when(reader.read(any(SyncReadRequest.class))).thenReturn(readResult(root));
        when(defaultWriter.write(any(SyncWriteRequest.class)))
                .thenReturn(SyncWriteResult.success(1));

        SyncResult result = execute(instance(true), "1");

        assertTrue(result.hasFailure());
        assertTrue(result.getFailReason().contains("Root[ID]"));
        assertTrue(result.getFailReason().contains("Shared[ROOT_ID]"));
        assertTrue(result.getFailReason().contains("关系值解析失败"));
        verify(duplicateKeyWriter, never()).write(any(SyncWriteRequest.class));
    }

    @Test
    void shouldFailAndRecordLedgerWhenReadWriteCountDiffers() {
        RootEntity root = root(1L, null);
        when(reader.read(any(SyncReadRequest.class))).thenReturn(readResult(root));
        when(defaultWriter.write(any(SyncWriteRequest.class)))
                .thenReturn(SyncWriteResult.success(0));

        SyncResult result = execute(instanceWithoutChildren(), "1");

        assertTrue(result.hasFailure());
        assertTrue(result.getFailReason().contains("同步数量不一致"));
        ArgumentCaptor<ItemControl> item = ArgumentCaptor.forClass(ItemControl.class);
        verify(controlService).createItem(item.capture());
        assertEquals(Integer.valueOf(1), item.getValue().getReadCount());
        assertEquals(Integer.valueOf(0), item.getValue().getWriteCount());
        assertEquals("FAILED", item.getValue().getSyncStatus());
    }

    private TransferInstance<RootEntity> instance(boolean failingResolver) {
        final TransferObjectRelation<RootEntity, Void> root = relation(ROOT);
        if (failingResolver) {
            root.children(SHARED, entity -> {
                throw new IllegalStateException("invalid relation");
            }, "ROOT_ID").end();
        } else {
            root.children(SHARED, RootEntity::sharedId, "ROOT_ID").end();
        }
        return new TransferInstance<RootEntity>() {
            @Override public String key() { return "boundary-transfer"; }
            @Override public TransferObjectDefinition<RootEntity> rootDefinition() { return ROOT; }
            @Override public TransferObjectRelation<RootEntity, Void> definitionRelation() { return root; }
        };
    }

    private TransferInstance<RootEntity> instanceWithoutChildren() {
        final TransferObjectRelation<RootEntity, Void> root = relation(ROOT);
        return new TransferInstance<RootEntity>() {
            @Override public String key() { return "root-only"; }
            @Override public TransferObjectDefinition<RootEntity> rootDefinition() { return ROOT; }
            @Override public TransferObjectRelation<RootEntity, Void> definitionRelation() { return root; }
        };
    }

    /** 通过 BatchExecutor 执行关系边界场景。 */
    private SyncResult execute(TransferInstance<?> instance, String rootIds) {
        BatchExecutor executor = new BatchExecutor(controlService, null, null, null, null,
                new TransferInstanceRegistry(Collections.singletonList(instance)),
                new RootIdsCodec(), reader, routedWriter());
        io.kkcoca.transfer.control.entity.BatchControl batch =
                new io.kkcoca.transfer.control.entity.BatchControl();
        batch.setId(2001L);
        batch.setTaskId(1001L);
        batch.setModule(instance.key());
        batch.setRootObjectType(instance.rootDefinition().getObjectType());
        batch.setRootIds(rootIds);
        return executor.transfer(batch);
    }

    private SyncReadResult readResult(TransferRecord... records) {
        return SyncReadResult.success(Arrays.asList(records),
                Collections.singletonList(records[0].getId()));
    }

    private RootEntity root(Long id, Long sharedId) {
        RootEntity entity = new RootEntity(sharedId);
        entity.setId(id);
        return entity;
    }

    private SharedEntity shared(Long id) {
        SharedEntity entity = new SharedEntity();
        entity.setId(id);
        return entity;
    }

    private static final class RootEntity extends TransferRecord {
        private final Long sharedId;
        private RootEntity(Long sharedId) { this.sharedId = sharedId; }
        Long sharedId() { return sharedId; }
    }

    private static final class SharedEntity extends TransferRecord {
    }
}
