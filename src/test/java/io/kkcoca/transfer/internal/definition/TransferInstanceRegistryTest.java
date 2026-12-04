package io.kkcoca.transfer.internal.definition;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.TransferInstanceRegistry;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static io.kkcoca.transfer.definition.TransferObjectRelation.relation;
import static org.junit.jupiter.api.Assertions.*;

/** {@link TransferInstanceRegistry} 装配校验测试。 */
class TransferInstanceRegistryTest {

    private static final TransferObjectDefinition<Order> ROOT =
            TransferObjectDefinition.of("Order", "T_ORDER", Order.class);
    private static final TransferObjectDefinition<Customer> OTHER =
            TransferObjectDefinition.of("Customer", "T_CUSTOMER", Customer.class);

    @Test
    void shouldIndexValidTransferInstanceByKey() {
        TransferInstance<Order> instance = instance("history-order", ROOT, relation(ROOT));

        TransferInstanceRegistry registry = new TransferInstanceRegistry(Collections.singletonList(instance));

        assertSame(instance, registry.find("history-order"));
        assertNull(registry.find("missing"));
        assertEquals(1, registry.instances().size());
        assertThrows(UnsupportedOperationException.class,
                () -> registry.instances().put("other", instance));
    }

    @Test
    void shouldRejectDuplicateOrIncompleteDefinitions() {
        TransferInstance<Order> first = instance("history-order", ROOT, relation(ROOT));
        TransferInstance<Order> duplicate = instance("history-order", ROOT, relation(ROOT));

        assertThrows(IllegalStateException.class,
                () -> new TransferInstanceRegistry(Arrays.asList(first, duplicate)));
        assertThrows(IllegalStateException.class,
                () -> new TransferInstanceRegistry(Collections.singletonList(instance(" ", ROOT, relation(ROOT)))));
        assertThrows(IllegalStateException.class,
                () -> new TransferInstanceRegistry(Collections.singletonList(
                        instance(" history-order ", ROOT, relation(ROOT)))));
        assertThrows(IllegalStateException.class,
                () -> new TransferInstanceRegistry(Collections.singletonList(instance("missing-root", null, relation(ROOT)))));
        assertThrows(IllegalStateException.class,
                () -> new TransferInstanceRegistry(Collections.singletonList(instance("missing-relation", ROOT, null))));
        assertThrows(IllegalStateException.class,
                () -> new TransferInstanceRegistry(Collections.singletonList(instanceWithWrongRelationRoot())));
        TransferObjectDefinition<Order> divergentRoot =
                TransferObjectDefinition.of("Order", "T_OTHER_ORDER", Order.class);
        assertThrows(IllegalStateException.class,
                () -> new TransferInstanceRegistry(Collections.singletonList(
                        instance("divergent-root", ROOT, relation(divergentRoot)))));
    }

    @Test
    void shouldExposeDefinitionsFromCompleteRelationWithoutSeparateRegistration() {
        TransferObjectRelation<Order, Void> root = relation(ROOT);
        root.children(OTHER, Order::getId, "ORDER_ID").end();

        TransferInstanceRegistry registry = new TransferInstanceRegistry(
                Collections.singletonList(instance("history-order", ROOT, root)));

        assertEquals(Arrays.asList(ROOT, OTHER), registry.definitions());
        assertThrows(UnsupportedOperationException.class,
                () -> registry.definitions().add(ROOT));
    }

    @Test
    void shouldRejectConflictingDefinitionsWithSameObjectType() {
        TransferObjectDefinition<Customer> conflicting =
                TransferObjectDefinition.of("Customer", "T_CUSTOMER", Customer.class)
                .withDuplicateKeyAsSuccess();
        TransferObjectRelation<Order, Void> firstRoot = relation(ROOT);
        firstRoot.children(OTHER, Order::getId, "ORDER_ID").end();
        TransferObjectRelation<Order, Void> secondRoot = relation(
                TransferObjectDefinition.of("Invoice", "T_INVOICE", Order.class));
        secondRoot.children(conflicting, Order::getId, "INVOICE_ID").end();

        assertThrows(IllegalStateException.class, () -> new TransferInstanceRegistry(Arrays.asList(
                instance("history-order", ROOT, firstRoot),
                instance("history-invoice", secondRoot.definition(), secondRoot))));
    }

    @Test
    void shouldRejectSameObjectTypeWhenExecutionPoliciesDiffer() {
        TransferObjectDefinition<Customer> duplicateKeyCustomer = TransferObjectDefinition.of(
                "Customer", "T_CUSTOMER", Customer.class).withDuplicateKeyAsSuccess();
        TransferObjectRelation<Order, Void> firstRoot = relation(ROOT);
        firstRoot.children(OTHER, Order::getId, "ORDER_ID").end();
        TransferObjectDefinition<Order> invoice = TransferObjectDefinition.of("Invoice", "T_INVOICE", Order.class);
        TransferObjectRelation<Order, Void> secondRoot = relation(invoice);
        secondRoot.children(duplicateKeyCustomer, Order::getId, "INVOICE_ID").end();

        assertThrows(IllegalStateException.class, () -> new TransferInstanceRegistry(Arrays.asList(
                instance("history-order", ROOT, firstRoot),
                instance("history-invoice", invoice, secondRoot))));
    }

    @Test
    void shouldRejectConflictingCleanPoliciesForSameObjectTypeInOneTransferInstance() {
        TransferObjectRelation<Order, Void> root = relation(ROOT);
        root.children(OTHER, Order::getId, "BUYER_ID").end();
        root.children(OTHER, Order::getId, "SELLER_ID").skipClean().end();

        assertThrows(IllegalStateException.class, () -> new TransferInstanceRegistry(
                Collections.singletonList(instance("history-order", ROOT, root))));
    }

    private <R extends TransferRecord> TransferInstance<R> instance(String key,
            TransferObjectDefinition<R> root, TransferObjectRelation<R, Void> relation) {
        return new TransferInstance<R>() {
            @Override public String key() { return key; }
            @Override public TransferObjectDefinition<R> rootDefinition() { return root; }
            @Override public TransferObjectRelation<R, Void> definitionRelation() { return relation; }
        };
    }

    @SuppressWarnings("unchecked")
    private TransferInstance<Order> instanceWithWrongRelationRoot() {
        return new TransferInstance<Order>() {
            @Override public String key() { return "wrong-root"; }
            @Override public TransferObjectDefinition<Order> rootDefinition() { return ROOT; }
            @Override public TransferObjectRelation<Order, Void> definitionRelation() {
                return (TransferObjectRelation<Order, Void>) (TransferObjectRelation<?, ?>) relation(OTHER);
            }
        };
    }

    static class Order extends TransferRecord { }
    static class Customer extends TransferRecord { }
}
