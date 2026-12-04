package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BatchExecutorRecursiveRelationTest {

    private static final TransferObjectDefinition<RootEntity> ROOT =
            TransferObjectDefinition.of("Root", "T_ROOT", RootEntity.class);
    private static final TransferObjectDefinition<SubprocessEntity> SUBPROCESS =
            TransferObjectDefinition.of("Subprocess", "T_SUBPROCESS", SubprocessEntity.class);
    private static final TransferObjectDefinition<MarkerEntity> MARKER =
            TransferObjectDefinition.of("Marker", "T_MARKER", MarkerEntity.class);

    private RecursiveReader reader;
    private RecordingWriter writer;
    private ControlService controlService;
    private List<ItemControl> recordedItems;

    @BeforeEach
    void setUp() {
        reader = new RecursiveReader();
        writer = new RecordingWriter();
        recordedItems = new ArrayList<ItemControl>();
        controlService = mock(ControlService.class);
        when(controlService.createItem(any(ItemControl.class)))
                .thenAnswer(invocation -> {
                    recordedItems.add(invocation.getArgument(0));
                    return (long) recordedItems.size();
                });
    }

    @Test
    void shouldFilterVisitedCandidatesAndReExpandNewAncestorRelations() {
        reader.initialRoot(root(1L, "process-1", 101L));
        reader.subprocess(subprocess(11L, "process-2"));
        reader.recursiveRoots(
                root(1L, "process-1", 101L),
                root(2L, null, 102L));

        SyncResult result = execute(transferInstance(), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertEquals(Arrays.asList("Root:1", "Subprocess:11", "Root:2", "Marker:0", "Marker:0"),
                writer.executions());
        assertEquals(Arrays.<Object>asList(102L, 101L), reader.markerRequestValues());
    }

    @Test
    void shouldSkipRecursiveWriterAndRelationsWhenAllCandidatesWereVisited() {
        reader.initialRoot(root(1L, "process-1", 101L));
        reader.subprocess(subprocess(11L, "process-1"));
        reader.recursiveRoots(root(1L, "process-1", 101L));

        SyncResult result = execute(transferInstance(), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertEquals(Arrays.asList("Root:1", "Subprocess:11", "Marker:0"), writer.executions());
        assertEquals(Collections.<Object>singletonList(101L), reader.markerRequestValues());
    }

    @Test
    void shouldCreateIndependentVisitedStateForEveryExecution() {
        reader.initialRoot(root(1L, null, null));

        SyncResult first = execute(transferInstance(), 1L);
        SyncResult second = execute(transferInstance(), 1L);

        assertFalse(first.hasFailure(), first.getFailReason());
        assertFalse(second.hasFailure(), second.getFailReason());
        assertEquals(Arrays.asList("Root:1", "Root:1"), writer.executions());
    }

    @Test
    void recursiveExecutionShouldReuseAncestorCleanPolicy() {
        reader.initialRoot(root(1L, "process-1", null));
        reader.subprocess(subprocess(11L, "process-2"));
        reader.recursiveRoots(root(2L, null, null));

        SyncResult result = execute(transferInstance(true, true), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertEquals(Arrays.asList(ItemCleanStatus.SKIPPED.name(), ItemCleanStatus.SKIPPED.name()),
                cleanStatuses("Root"));
        assertEquals(Collections.singletonList(ItemCleanStatus.NOT_CLEANED.name()),
                cleanStatuses("Subprocess"));
    }

    private TransferInstance<RootEntity> transferInstance() {
        return transferInstance(false, false);
    }

    private TransferInstance<RootEntity> transferInstance(boolean rootCleanSkipped, boolean cleanEnabled) {
        final TransferObjectRelation<RootEntity, Void> root = relation(ROOT);
        if (rootCleanSkipped) {
            root.skipClean();
        }
        root.children(SUBPROCESS, RootEntity::processId, "MAIN_PROCESS_ID")
                .recursive(ROOT, SubprocessEntity::processId, "PROCESS_ID")
                .end();
        root.children(MARKER, RootEntity::markerId, "ID").end();
        return new TransferInstance<RootEntity>() {
            @Override public String key() { return "recursive-transfer"; }
            @Override public TransferObjectDefinition<RootEntity> rootDefinition() { return ROOT; }
            @Override public TransferObjectRelation<RootEntity, Void> definitionRelation() { return root; }
            @Override public boolean cleanEnabled() { return cleanEnabled; }
        };
    }

    private List<String> cleanStatuses(String objectType) {
        List<String> statuses = new ArrayList<String>();
        for (ItemControl item : recordedItems) {
            if (objectType.equals(item.getObjectType())) {
                statuses.add(item.getCleanStatus());
            }
        }
        return statuses;
    }

    /** 通过 BatchExecutor 的稳定 Batch 入口执行递归关系图。 */
    private SyncResult execute(TransferInstance<?> instance, Long... ids) {
        BatchExecutor executor = new BatchExecutor(controlService, null, null, null, null,
                new TransferInstanceRegistry(Collections.singletonList(instance)),
                new RootIdsCodec(), reader, writer);
        io.kkcoca.transfer.control.entity.BatchControl batch =
                new io.kkcoca.transfer.control.entity.BatchControl();
        batch.setId(2001L);
        batch.setTaskId(1001L);
        batch.setModule(instance.key());
        batch.setRootObjectType(instance.rootDefinition().getObjectType());
        batch.setRootIds(new RootIdsCodec().encode(Arrays.asList(ids)));
        return executor.transfer(batch);
    }

    private RootEntity root(Long id, String processId, Long markerId) {
        RootEntity entity = new RootEntity(processId, markerId);
        entity.setId(id);
        return entity;
    }

    private SubprocessEntity subprocess(Long id, String processId) {
        SubprocessEntity entity = new SubprocessEntity(processId);
        entity.setId(id);
        return entity;
    }

    private static final class RecursiveReader implements SyncReader {
        private List<RootEntity> initialRoots = Collections.emptyList();
        private List<RootEntity> recursiveRoots = Collections.emptyList();
        private List<SubprocessEntity> subprocesses = Collections.emptyList();
        private final List<Object> markerRequestValues = new ArrayList<Object>();

        void initialRoot(RootEntity... roots) { initialRoots = Arrays.asList(roots); }
        void recursiveRoots(RootEntity... roots) { recursiveRoots = Arrays.asList(roots); }
        void subprocess(SubprocessEntity... values) { subprocesses = Arrays.asList(values); }

        @Override
        public SyncReadResult read(SyncReadRequest request) {
            String objectType = request.getDefinition().getObjectType();
            String filterColumn = request.getSyncRequest().getFilterColumn();
            if (ROOT.getObjectType().equals(objectType)) {
                return result("ID".equals(filterColumn) ? initialRoots : recursiveRoots);
            }
            if (SUBPROCESS.getObjectType().equals(objectType)) {
                return result(subprocesses);
            }
            markerRequestValues.addAll(request.getSyncRequest().getValues());
            return SyncReadResult.success(
                    Collections.<TransferRecord>emptyList(), Collections.<Long>emptyList());
        }

        List<Object> markerRequestValues() { return markerRequestValues; }

        private SyncReadResult result(List<? extends TransferRecord> records) {
            List<Long> ids = new ArrayList<Long>();
            for (TransferRecord record : records) {
                ids.add(record.getId());
            }
            return SyncReadResult.success(records, ids);
        }
    }

    private static final class RecordingWriter implements SyncWriter {
        private final List<String> executions = new ArrayList<String>();

        @Override
        public SyncWriteResult write(SyncWriteRequest request) {
            long firstId = request.getRecords().isEmpty()
                    ? 0L : request.getRecords().get(0).getId();
            executions.add(request.getDefinition().getObjectType() + ":" + firstId);
            return SyncWriteResult.success(request.getRecords().size());
        }

        List<String> executions() { return executions; }
    }

    private static final class RootEntity extends TransferRecord {
        private final String processId;
        private final Long markerId;
        private RootEntity(String processId, Long markerId) {
            this.processId = processId;
            this.markerId = markerId;
        }
        String processId() { return processId; }
        Long markerId() { return markerId; }
    }

    private static final class SubprocessEntity extends TransferRecord {
        private final String processId;
        private SubprocessEntity(String processId) { this.processId = processId; }
        String processId() { return processId; }
    }

    private static final class MarkerEntity extends TransferRecord {
    }
}
