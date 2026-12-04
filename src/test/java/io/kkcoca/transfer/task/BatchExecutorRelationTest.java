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
import io.kkcoca.transfer.stage.sync.SyncRequest;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BatchExecutorRelationTest {

    private static final TransferObjectDefinition<OrderEntity> ORDER =
            TransferObjectDefinition.of("Order", "T_ORDER", OrderEntity.class);
    private static final TransferObjectDefinition<OrderLineEntity> ORDER_LINE =
            TransferObjectDefinition.of("OrderLine", "T_ORDER_LINE", OrderLineEntity.class);
    private static final TransferObjectDefinition<ProductEntity> PRODUCT =
            TransferObjectDefinition.of("Product", "T_PRODUCT", ProductEntity.class);
    private static final TransferObjectDefinition<OrderAuditEntity> ORDER_AUDIT =
            TransferObjectDefinition.of("OrderAudit", "T_ORDER_AUDIT", OrderAuditEntity.class);

    private StubReader reader;
    private StubWriter writer;
    private List<ItemControl> createdItems;
    private ControlService controlService;

    @BeforeEach
    void setUp() {
        reader = new StubReader();
        writer = new StubWriter();
        createdItems = new ArrayList<ItemControl>();
        controlService = mock(ControlService.class);
        when(controlService.createItem(any(ItemControl.class)))
                .thenAnswer(invocation -> {
                    ItemControl item = invocation.getArgument(0);
                    createdItems.add(item);
                    return (long) createdItems.size();
                });
    }

    @Test
    void shouldExecuteChildrenDepthFirstInDefinitionOrder() {
        reader.respond(ORDER, entities(order(1L, 10L), order(2L, 10L)));
        reader.respond(ORDER_LINE, entities(orderLine(11L, 101L), orderLine(12L, 102L)));
        reader.respond(PRODUCT, entities(product(101L), product(102L)));
        reader.respond(ORDER_AUDIT, entities(orderAudit(21L)));

        SyncResult result = execute(transferInstance(), 1L, 2L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertEquals(Arrays.asList("Order", "OrderLine", "Product", "OrderAudit"),
                writer.executedObjectTypes());
        assertEquals(new LinkedHashSet<Object>(Collections.<Object>singletonList(10L)),
                reader.requestValues("OrderLine"));
        assertEquals(new LinkedHashSet<Object>(Arrays.<Object>asList(101L, 102L)),
                reader.requestValues("Product"));
    }

    @Test
    void shouldSkipRelationWhenParentValuesAreEmpty() {
        reader.respond(ORDER, entities(order(1L, null)));

        SyncResult result = execute(transferInstance(), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertEquals(Collections.singletonList("Order"), writer.executedObjectTypes());
        assertFalse(reader.wasRequested("OrderLine"));
        assertFalse(reader.wasRequested("OrderAudit"));
    }

    /**
     * 关系值为空白串时必须跳过子关系读取。
     * 复现真实库脏数据：归档记录上的空 PROCESS_ID 等空白关联列，
     * 子表过滤列为数值列时空白串下传会导致 JDBC 绑定 NumberFormatException 使整批 SYNC 失败。
     */
    @Test
    void shouldSkipRelationWhenParentValueIsBlankString() {
        reader.respond(ORDER, entities(order(1L, 10L)));

        SyncResult result = execute(textRelationInstance("  "), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertEquals(Collections.singletonList("Order"), writer.executedObjectTypes());
        assertFalse(reader.wasRequested("OrderLine"));
    }

    /** 非空白的字符型关系值必须原样保留并下传，不能被空白过滤误伤。 */
    @Test
    void shouldKeepNonBlankTextRelationValue() {
        reader.respond(ORDER, entities(order(1L, 10L)));
        reader.respond(ORDER_LINE, entities(orderLine(11L, 101L)));

        SyncResult result = execute(textRelationInstance("10"), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertTrue(reader.wasRequested("OrderLine"));
        assertEquals(new LinkedHashSet<Object>(Collections.<Object>singletonList("10")),
                reader.requestValues("OrderLine"));
    }

    /** 构造一个子关系过滤值固定为给定字符串的转储定义，用于验证关系值清洗。 */
    private TransferInstance<OrderEntity> textRelationInstance(final String relationValue) {
        final TransferObjectRelation<OrderEntity, Void> root = relation(ORDER);
        root.children(ORDER_LINE, entity -> relationValue, "GROUP_ID").end();
        return new TransferInstance<OrderEntity>() {
            @Override public String key() { return "order-transfer"; }
            @Override public TransferObjectDefinition<OrderEntity> rootDefinition() { return ORDER; }
            @Override public TransferObjectRelation<OrderEntity, Void> definitionRelation() { return root; }
        };
    }

    @Test
    void shouldStopBeforeSiblingWhenChildExecutionFails() {
        reader.respond(ORDER, entities(order(1L, 10L)));
        reader.respond(ORDER_LINE, entities(orderLine(11L, 101L)));
        writer.fail("OrderLine", "订单明细写入失败");

        SyncResult result = execute(transferInstance(), 1L);

        assertTrue(result.hasFailure());
        assertTrue(result.getFailReason().contains("Order[ID]"));
        assertTrue(result.getFailReason().contains("OrderLine[GROUP_ID]"));
        assertTrue(result.getFailReason().contains("订单明细写入失败"));
        assertEquals(Arrays.asList("Order", "OrderLine"), writer.executedObjectTypes());
        assertFalse(reader.wasRequested("Product"));
        assertFalse(reader.wasRequested("OrderAudit"));
    }

    @Test
    void shouldPersistSkippedCleanStatusWhenTransferCleanIsDisabledByDefault() {
        reader.respond(ORDER, entities(order(1L, 10L)));
        reader.respond(ORDER_LINE, entities(orderLine(11L, 101L)));
        reader.respond(PRODUCT, entities(product(101L)));
        reader.respond(ORDER_AUDIT, entities(orderAudit(21L)));

        SyncResult result = execute(transferInstance(), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        assertTrue(createdItems.stream().allMatch(item ->
                ItemCleanStatus.SKIPPED.name().equals(item.getCleanStatus())));
    }

    @Test
    void shouldPersistRelationCleanPolicyWhenTransferCleanIsEnabled() {
        reader.respond(ORDER, entities(order(1L, 10L)));
        reader.respond(ORDER_LINE, entities(orderLine(11L, 101L)));
        reader.respond(PRODUCT, entities(product(101L)));
        reader.respond(ORDER_AUDIT, entities(orderAudit(21L)));

        SyncResult result = execute(cleanTransferInstance(), 1L);

        assertFalse(result.hasFailure(), result.getFailReason());
        Map<String, String> cleanStatuses = new LinkedHashMap<String, String>();
        for (ItemControl item : createdItems) {
            cleanStatuses.put(item.getObjectType(), item.getCleanStatus());
        }
        assertEquals(ItemCleanStatus.NOT_CLEANED.name(), cleanStatuses.get("Order"));
        assertEquals(ItemCleanStatus.NOT_CLEANED.name(), cleanStatuses.get("OrderLine"));
        assertEquals(ItemCleanStatus.NOT_CLEANED.name(), cleanStatuses.get("Product"));
        assertEquals(ItemCleanStatus.SKIPPED.name(), cleanStatuses.get("OrderAudit"));
    }

    private TransferInstance<OrderEntity> transferInstance() {
        return transferInstance(false);
    }

    private TransferInstance<OrderEntity> cleanTransferInstance() {
        return transferInstance(true);
    }

    private TransferInstance<OrderEntity> transferInstance(boolean cleanEnabled) {
        final TransferObjectRelation<OrderEntity, Void> root = relation(ORDER);
        root.children(ORDER_LINE, OrderEntity::groupId, "GROUP_ID")
                .children(PRODUCT, OrderLineEntity::productId, "ID")
                .end().end();
        root.children(ORDER_AUDIT, OrderEntity::groupId, "GROUP_ID").skipClean().end();
        return new TransferInstance<OrderEntity>() {
            @Override public String key() { return "order-transfer"; }
            @Override public TransferObjectDefinition<OrderEntity> rootDefinition() { return ORDER; }
            @Override public TransferObjectRelation<OrderEntity, Void> definitionRelation() { return root; }
            @Override public boolean cleanEnabled() { return cleanEnabled; }
        };
    }

    /** 通过 BatchExecutor 的稳定 Batch 入口执行关系图。 */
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

    private List<? extends TransferRecord> entities(TransferRecord... entities) {
        return Arrays.asList(entities);
    }

    private OrderEntity order(Long id, Long groupId) {
        OrderEntity entity = new OrderEntity(groupId);
        entity.setId(id);
        return entity;
    }

    private OrderLineEntity orderLine(Long id, Long productId) {
        OrderLineEntity entity = new OrderLineEntity(productId);
        entity.setId(id);
        return entity;
    }

    private ProductEntity product(Long id) {
        ProductEntity entity = new ProductEntity();
        entity.setId(id);
        return entity;
    }

    private OrderAuditEntity orderAudit(Long id) {
        OrderAuditEntity entity = new OrderAuditEntity();
        entity.setId(id);
        return entity;
    }

    private static final class StubReader implements SyncReader {
        private final Map<String, List<? extends TransferRecord>> responses =
                new LinkedHashMap<String, List<? extends TransferRecord>>();
        private final Map<String, SyncRequest> requests = new LinkedHashMap<String, SyncRequest>();

        void respond(TransferObjectDefinition<?> definition, List<? extends TransferRecord> records) {
            responses.put(definition.getObjectType(), records);
        }

        @Override
        public SyncReadResult read(SyncReadRequest request) {
            String objectType = request.getDefinition().getObjectType();
            requests.put(objectType, request.getSyncRequest());
            List<? extends TransferRecord> records = responses.get(objectType);
            if (records == null) {
                records = Collections.emptyList();
            }
            List<Long> objectIds = new ArrayList<Long>();
            for (TransferRecord record : records) {
                objectIds.add(record.getId());
            }
            return SyncReadResult.success(records, objectIds);
        }

        boolean wasRequested(String objectType) {
            return requests.containsKey(objectType);
        }

        LinkedHashSet<Object> requestValues(String objectType) {
            return new LinkedHashSet<Object>(requests.get(objectType).getValues());
        }
    }

    private static final class StubWriter implements SyncWriter {
        private final List<String> executedObjectTypes = new ArrayList<String>();
        private final Map<String, String> failures = new LinkedHashMap<String, String>();

        @Override
        public SyncWriteResult write(SyncWriteRequest request) {
            String objectType = request.getDefinition().getObjectType();
            executedObjectTypes.add(objectType);
            String failure = failures.get(objectType);
            return failure == null
                    ? SyncWriteResult.success(request.getRecords().size())
                    : SyncWriteResult.failure(0, failure);
        }

        void fail(String objectType, String reason) {
            failures.put(objectType, reason);
        }

        List<String> executedObjectTypes() {
            return executedObjectTypes;
        }
    }

    private static final class OrderEntity extends TransferRecord {
        private final Long groupId;
        private OrderEntity(Long groupId) { this.groupId = groupId; }
        Long groupId() { return groupId; }
    }

    private static final class OrderLineEntity extends TransferRecord {
        private final Long productId;
        private OrderLineEntity(Long productId) { this.productId = productId; }
        Long productId() { return productId; }
    }

    private static final class ProductEntity extends TransferRecord {
    }

    private static final class OrderAuditEntity extends TransferRecord {
    }
}
