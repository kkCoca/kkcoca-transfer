package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.sync.SyncReadResult;
import io.kkcoca.transfer.stage.sync.SyncReader;
import io.kkcoca.transfer.stage.sync.SyncResult;
import io.kkcoca.transfer.stage.sync.SyncWriteRequest;
import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import io.kkcoca.transfer.stage.sync.SyncWriter;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BatchExecutorRelationSchedulingTest {

    private static final TransferObjectDefinition<RootEntity> ROOT =
            TransferObjectDefinition.of("Root", "T_ROOT", RootEntity.class);
    private static final TransferObjectDefinition<ChildEntity> FIRST =
            TransferObjectDefinition.of("First", "T_FIRST", ChildEntity.class);
    private static final TransferObjectDefinition<ChildEntity> SECOND =
            TransferObjectDefinition.of("Second", "T_SECOND", ChildEntity.class);

    private RecordingWriter writer;
    private SyncReader reader;
    private ControlService controlService;

    @BeforeEach
    void setUp() {
        writer = new RecordingWriter();
        reader = request -> {
            String objectType = request.getDefinition().getObjectType();
            TransferRecord record = ROOT.getObjectType().equals(objectType)
                    ? root(1L) : child(11L);
            return SyncReadResult.success(Collections.singletonList(record),
                    Collections.singletonList(record.getId()));
        };
        controlService = mock(ControlService.class);
        when(controlService.createItem(any(ItemControl.class)))
                .thenAnswer(invocation -> 1L);
    }

    @Test
    void shouldExecuteEarlierChildBeforeResolvingLaterSibling() {
        AtomicBoolean laterResolverCalled = new AtomicBoolean();

        SyncResult result = execute(instance(laterResolverCalled));

        assertTrue(result.hasFailure());
        assertEquals(java.util.Arrays.asList("Root", "First"), writer.executions);
        assertTrue(laterResolverCalled.get());
    }

    @Test
    void shouldNotResolveLaterSiblingWhenEarlierChildFails() {
        AtomicBoolean laterResolverCalled = new AtomicBoolean();
        writer.failFirst = true;

        SyncResult result = execute(instance(laterResolverCalled));

        assertTrue(result.hasFailure());
        assertEquals(java.util.Arrays.asList("Root", "First"), writer.executions);
        assertTrue(!laterResolverCalled.get());
    }

    private TransferInstance<RootEntity> instance(AtomicBoolean laterResolverCalled) {
        final TransferObjectRelation<RootEntity, Void> root = relation(ROOT);
        root.children(FIRST, RootEntity::childId, "ROOT_ID").end();
        root.children(SECOND, entity -> {
            laterResolverCalled.set(true);
            throw new IllegalStateException("later relation failed");
        }, "ROOT_ID").end();
        return new TransferInstance<RootEntity>() {
            @Override public String key() { return "scheduling-transfer"; }
            @Override public TransferObjectDefinition<RootEntity> rootDefinition() { return ROOT; }
            @Override public TransferObjectRelation<RootEntity, Void> definitionRelation() { return root; }
        };
    }

    /** 通过 BatchExecutor 执行兄弟关系调度场景。 */
    private SyncResult execute(TransferInstance<?> instance) {
        BatchExecutor executor = new BatchExecutor(controlService, null, null, null, null,
                new TransferInstanceRegistry(Collections.singletonList(instance)),
                new RootIdsCodec(), reader, writer);
        io.kkcoca.transfer.control.entity.BatchControl batch =
                new io.kkcoca.transfer.control.entity.BatchControl();
        batch.setId(2001L);
        batch.setTaskId(1001L);
        batch.setModule(instance.key());
        batch.setRootObjectType(instance.rootDefinition().getObjectType());
        batch.setRootIds("1");
        return executor.transfer(batch);
    }

    private RootEntity root(Long id) {
        RootEntity entity = new RootEntity(10L);
        entity.setId(id);
        return entity;
    }

    private ChildEntity child(Long id) {
        ChildEntity entity = new ChildEntity();
        entity.setId(id);
        return entity;
    }

    private static final class RecordingWriter implements SyncWriter {
        private final List<String> executions = new ArrayList<String>();
        private boolean failFirst;

        @Override
        public SyncWriteResult write(SyncWriteRequest request) {
            String objectType = request.getDefinition().getObjectType();
            executions.add(objectType);
            if (failFirst && FIRST.getObjectType().equals(objectType)) {
                return SyncWriteResult.failure(0, "first child failed");
            }
            return SyncWriteResult.success(request.getRecords().size());
        }
    }

    private static final class RootEntity extends TransferRecord {
        private final Long childId;
        private RootEntity(Long childId) { this.childId = childId; }
        Long childId() { return childId; }
    }

    private static final class ChildEntity extends TransferRecord {
    }
}
