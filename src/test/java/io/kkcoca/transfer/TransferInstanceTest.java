package io.kkcoca.transfer;

import io.kkcoca.transfer.definition.TransferObject;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.*;

/** {@link TransferInstance} 中性任务定义入口测试。 */
class TransferInstanceTest {

    private static final TransferObjectDefinition<Order> ORDER = TransferObjectDefinition.from(Order.class);
    private static final TransferObjectDefinition<OrderItem> ORDER_ITEM = TransferObjectDefinition.from(OrderItem.class);
    private static final TransferObjectDefinition<ProductSnapshot> PRODUCT_SNAPSHOT =
            TransferObjectDefinition.from(ProductSnapshot.class);
    private static final TransferObjectDefinition<Customer> CUSTOMER = TransferObjectDefinition.from(Customer.class);
    private static final TransferObjectDefinition<SubOrder> SUB_ORDER = TransferObjectDefinition.from(SubOrder.class);

    @Test
    void shouldDefineCompleteRootObjectRelationWithChildrenAndRecursiveReference() {
        TransferInstance<Order> instance = historyOrderTransfer();

        assertEquals("history-order", instance.key());
        assertSame(ORDER, instance.rootDefinition());

        TransferObjectRelation<Order, Void> root = instance.definitionRelation();
        assertSame(ORDER, root.definition());
        assertEquals(3, root.childRelations().size());

        TransferObjectRelation<?, ?> orderItem = root.childRelations().get(0).relation();
        assertSame(ORDER_ITEM, orderItem.definition());
        assertEquals("ORDER_ID", root.childRelations().get(0).childFilterColumn());
        assertEquals(1001L, root.childRelations().get(0).parentValueResolver().apply(order(1001L, 2001L)));
        assertEquals(1, orderItem.childRelations().size());
        assertSame(PRODUCT_SNAPSHOT, orderItem.childRelations().get(0).relation().definition());

        TransferObjectRelation<?, ?> customer = root.childRelations().get(1).relation();
        assertSame(CUSTOMER, customer.definition());
        assertEquals(2001L, root.childRelations().get(1).parentValueResolver().apply(order(1001L, 2001L)));

        TransferObjectRelation<?, ?> subOrder = root.childRelations().get(2).relation();
        assertSame(SUB_ORDER, subOrder.definition());
        assertEquals(1, subOrder.recursiveRelations().size());
        TransferObjectRelation.RecursiveRelation recursive = subOrder.recursiveRelations().get(0);
        assertSame(ORDER, recursive.ancestorDefinition());
        assertEquals("ID", recursive.ancestorFilterColumn());
        assertEquals(3001L, recursive.currentValueResolver().apply(subOrder(3001L)));
    }

    @Test
    void shouldUseRootTableAndAllRequestParametersByDefault() {
        TransferInstance<Order> instance = historyOrderTransfer();
        TransferRequest request = new TransferRequest()
                .parameter("status", "COMPLETED")
                .parameter("completedBefore", 1000L);

        assertEquals("select ID from T_ORDER order by ID", instance.buildRootIdSql(request));
        assertEquals(request.parameters(), instance.buildRootIdParameters(request));
        assertEquals(0, instance.buildRootIdParameters(null).size());
        assertFalse(instance.cleanEnabled());
    }

    @Test
    void shouldRequireTransferInstanceToEnableCleanExplicitly() {
        TransferInstance<Order> instance = new TransferInstance<Order>() {
            @Override public String key() { return "clean-order"; }
            @Override public TransferObjectDefinition<Order> rootDefinition() { return ORDER; }
            @Override public TransferObjectRelation<Order, Void> definitionRelation() { return relation(ORDER); }
            @Override public boolean cleanEnabled() { return true; }
        };

        assertTrue(instance.cleanEnabled());
    }

    @Test
    void shouldAllowBusinessToOverrideRootIdSqlOnly() {
        TransferInstance<Order> instance = historyOrderTransferWithSql();
        TransferRequest request = new TransferRequest()
                .parameter("status", "COMPLETED")
                .parameter("completedBefore", 1000L);

        assertEquals("select ID from T_ORDER where STATUS = :status "
                + "and COMPLETED_TIME < :completedBefore order by ID",
                instance.buildRootIdSql(request));
        assertEquals(request.parameters(), instance.buildRootIdParameters(request));
    }

    @Test
    void shouldAllowBusinessToConvertRequestParameters() {
        TransferInstance<Order> instance = historyOrderTransferWithConvertedParameters();
        TransferRequest request = new TransferRequest().parameter("archiveYears", 2);

        Map<String, Object> parameters = instance.buildRootIdParameters(request);

        assertEquals("COMPLETED", parameters.get("status"));
        assertEquals(2, parameters.get("archiveYears"));
    }

    @Test
    void shouldFailDefaultSqlWhenRootDefinitionIsMissing() {
        TransferInstance<Order> instance = new TransferInstance<Order>() {
            @Override public String key() { return "invalid"; }
            @Override public TransferObjectDefinition<Order> rootDefinition() { return null; }
            @Override public TransferObjectRelation<Order, Void> definitionRelation() { return relation(ORDER); }
        };

        assertThrows(IllegalStateException.class,
                () -> instance.buildRootIdSql(new TransferRequest()));
    }

    @Test
    void shouldRejectIncompleteProgrammaticObjectDefinition() {
        assertThrows(IllegalArgumentException.class,
                () -> TransferObjectDefinition.of(" ", "T_ORDER", Order.class));
        assertThrows(IllegalArgumentException.class,
                () -> TransferObjectDefinition.of("Order", " ", Order.class));
        assertThrows(IllegalArgumentException.class,
                () -> TransferObjectDefinition.of("Order", "T_ORDER", null));
    }

    private TransferInstance<Order> historyOrderTransfer() {
        final TransferObjectRelation<Order, Void> definitionRelation = relation(ORDER)
                .children(ORDER_ITEM, Order::getId, "ORDER_ID")
                    .children(PRODUCT_SNAPSHOT, OrderItem::getProductSnapshotId, "ID")
                    .end()
                .end()
                .children(CUSTOMER, Order::getCustomerId, "ID")
                .end()
                .children(SUB_ORDER, Order::getId, "PARENT_ORDER_ID")
                    .recursive(ORDER, SubOrder::getOrderId, "ID")
                .end();

        return new TransferInstance<Order>() {
            @Override public String key() { return "history-order"; }
            @Override public TransferObjectDefinition<Order> rootDefinition() { return ORDER; }
            @Override public TransferObjectRelation<Order, Void> definitionRelation() { return definitionRelation; }
        };
    }

    private TransferInstance<Order> historyOrderTransferWithSql() {
        return new TransferInstance<Order>() {
            @Override public String key() { return "history-order"; }
            @Override public TransferObjectDefinition<Order> rootDefinition() { return ORDER; }
            @Override public TransferObjectRelation<Order, Void> definitionRelation() { return relation(ORDER); }

            @Override
            public String buildRootIdSql(TransferRequest request) {
                return "select ID from T_ORDER where STATUS = :status "
                        + "and COMPLETED_TIME < :completedBefore order by ID";
            }
        };
    }

    private TransferInstance<Order> historyOrderTransferWithConvertedParameters() {
        return new TransferInstance<Order>() {
            @Override public String key() { return "history-order"; }
            @Override public TransferObjectDefinition<Order> rootDefinition() { return ORDER; }
            @Override public TransferObjectRelation<Order, Void> definitionRelation() { return relation(ORDER); }

            @Override
            public Map<String, Object> buildRootIdParameters(TransferRequest request) {
                Map<String, Object> parameters = new LinkedHashMap<String, Object>();
                parameters.put("status", "COMPLETED");
                parameters.put("archiveYears", request.parameter("archiveYears", Integer.class));
                return parameters;
            }
        };
    }

    private Order order(Long id, Long customerId) {
        Order order = new Order();
        order.setId(id);
        order.setCustomerId(customerId);
        return order;
    }

    private SubOrder subOrder(Long orderId) {
        SubOrder subOrder = new SubOrder();
        subOrder.setOrderId(orderId);
        return subOrder;
    }

    @TransferObject(objectType = "Order", tableName = "T_ORDER")
    static class Order extends TransferRecord {
        Long getCustomerId() { return getLong("CUSTOMER_ID"); }
        void setCustomerId(Long value) { set("CUSTOMER_ID", value); }
    }

    @TransferObject(objectType = "OrderItem", tableName = "T_ORDER_ITEM")
    static class OrderItem extends TransferRecord {
        Long getProductSnapshotId() { return getLong("PRODUCT_SNAPSHOT_ID"); }
    }

    @TransferObject(objectType = "ProductSnapshot", tableName = "T_PRODUCT_SNAPSHOT")
    static class ProductSnapshot extends TransferRecord {
    }

    @TransferObject(objectType = "Customer", tableName = "T_CUSTOMER")
    static class Customer extends TransferRecord {
    }

    @TransferObject(objectType = "SubOrder", tableName = "T_SUB_ORDER")
    static class SubOrder extends TransferRecord {
        Long getOrderId() { return getLong("ORDER_ID"); }
        void setOrderId(Long value) { set("ORDER_ID", value); }
    }
}
