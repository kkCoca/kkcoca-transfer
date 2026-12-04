package io.kkcoca.transfer.scenario.order;

import io.kkcoca.transfer.TransferRequest;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 历史订单转储定义示例的结构校验，保证文档引用的示例关系图持续有效。 */
class HistoryOrderTransferDefinitionTest {

    private final HistoryOrderTransferDefinition instance = new HistoryOrderTransferDefinition();

    @Test
    void shouldDeclareKeyRootAndCompleteRelationGraph() {
        assertEquals("history-order", instance.key());
        assertEquals("Order", instance.rootDefinition().getObjectType());
        assertEquals("SCN_ORDER", instance.rootDefinition().getTableName());

        TransferObjectRelation<HistoryOrderTransferDefinition.OrderRecord, Void> root = instance.definitionRelation();
        assertEquals(5, root.childRelations().size());
        assertFalse(root.cleanSkipped());

        TransferObjectRelation<?, ?> orderItem = root.childRelations().get(0).relation();
        assertEquals("OrderItem", orderItem.definition().getObjectType());
        assertEquals("ORDER_ID", root.childRelations().get(0).childFilterColumn());
        assertEquals(1, orderItem.childRelations().size());
        assertEquals("Product", orderItem.childRelations().get(0).relation().definition().getObjectType());

        assertEquals("Payment", root.childRelations().get(1).relation().definition().getObjectType());
        assertEquals("Logistics", root.childRelations().get(2).relation().definition().getObjectType());

        TransferObjectRelation<?, ?> customer = root.childRelations().get(3).relation();
        assertEquals("Customer", customer.definition().getObjectType());
        assertEquals("ID", root.childRelations().get(3).childFilterColumn());
        assertTrue(customer.cleanSkipped());

        TransferObjectRelation<?, ?> orderLink = root.childRelations().get(4).relation();
        assertEquals("OrderLink", orderLink.definition().getObjectType());
        assertEquals(1, orderLink.recursiveRelations().size());
        TransferObjectRelation.RecursiveRelation recursive = orderLink.recursiveRelations().get(0);
        assertEquals("Order", recursive.ancestorDefinition().getObjectType());
        assertEquals("ID", recursive.ancestorFilterColumn());
    }

    @Test
    void shouldScopeRootIdsByCutoffParameter() {
        TransferRequest request = new TransferRequest().parameter("cutoff", 1000L);

        assertTrue(instance.buildRootIdSql(request).contains("SCN_ORDER"));
        assertEquals(1000L, instance.buildRootIdParameters(request).get("cutoff"));
    }

    @Test
    void shouldKeepCleanDisabledByDefaultAndAllowExplicitOptIn() {
        assertFalse(instance.cleanEnabled());
        assertTrue(new CleanHistoryOrderTransferDefinition().cleanEnabled());
    }
}
