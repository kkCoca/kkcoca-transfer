package io.kkcoca.transfer.scenario.order;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferRequest;
import io.kkcoca.transfer.definition.TransferObject;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;

import java.util.Collections;
import java.util.Map;

/** 开源用户视角的历史订单转储定义。 */
public class HistoryOrderTransferDefinition
        extends TransferInstance<HistoryOrderTransferDefinition.OrderRecord> {

    public static final String TRANSFER_KEY = "history-order";

    private static final TransferObjectDefinition<OrderRecord> ORDER =
            TransferObjectDefinition.from(OrderRecord.class);
    private static final TransferObjectDefinition<OrderItemRecord> ORDER_ITEM =
            TransferObjectDefinition.from(OrderItemRecord.class);
    private static final TransferObjectDefinition<ProductRecord> PRODUCT =
            TransferObjectDefinition.from(ProductRecord.class);
    private static final TransferObjectDefinition<PaymentRecord> PAYMENT =
            TransferObjectDefinition.from(PaymentRecord.class);
    private static final TransferObjectDefinition<LogisticsRecord> LOGISTICS =
            TransferObjectDefinition.from(LogisticsRecord.class);
    private static final TransferObjectDefinition<CustomerRecord> CUSTOMER =
            TransferObjectDefinition.from(CustomerRecord.class);
    private static final TransferObjectDefinition<OrderLinkRecord> ORDER_LINK =
            TransferObjectDefinition.from(OrderLinkRecord.class);

    private final TransferObjectRelation<OrderRecord, Void> relation = relation();

    @Override
    public String key() {
        return TRANSFER_KEY;
    }

    @Override
    public TransferObjectDefinition<OrderRecord> rootDefinition() {
        return ORDER;
    }

    @Override
    public TransferObjectRelation<OrderRecord, Void> definitionRelation() {
        return relation;
    }

    @Override
    public String buildRootIdSql(TransferRequest request) {
        return "select ID from SCN_ORDER "
                + "where STATUS='DONE' and COMPLETED_AT < :cutoff order by ID";
    }

    @Override
    public Map<String, Object> buildRootIdParameters(TransferRequest request) {
        return Collections.<String, Object>singletonMap(
                "cutoff", request.parameter("cutoff", Long.class));
    }

    /** 定义主对象、普通子对象、多级对象、共享对象和递归对象。 */
    private static TransferObjectRelation<OrderRecord, Void> relation() {
        TransferObjectRelation<OrderRecord, Void> root = TransferObjectRelation.relation(ORDER);
        root.children(ORDER_ITEM, OrderRecord::getId, "ORDER_ID")
                .children(PRODUCT, OrderItemRecord::getProductId, "ID")
                .end()
                .end();
        root.children(PAYMENT, OrderRecord::getId, "ORDER_ID").end();
        root.children(LOGISTICS, OrderRecord::getId, "ORDER_ID").end();
        root.children(CUSTOMER, OrderRecord::getCustomerId, "ID")
                .skipClean()
                .end();
        root.children(ORDER_LINK, OrderRecord::getId, "ORDER_ID")
                .recursive(ORDER, OrderLinkRecord::getRelatedOrderId, "ID")
                .end();
        return root;
    }

    @TransferObject(objectType = "Order", tableName = "SCN_ORDER")
    public static class OrderRecord extends TransferRecord {
        public Long getCustomerId() {
            return getLong("CUSTOMER_ID");
        }
    }

    @TransferObject(objectType = "OrderItem", tableName = "SCN_ORDER_ITEM")
    public static class OrderItemRecord extends TransferRecord {
        public Long getProductId() {
            return getLong("PRODUCT_ID");
        }
    }

    @TransferObject(
            objectType = "Product",
            tableName = "SCN_PRODUCT",
            duplicateKeyAsSuccess = true,
            sharedCleanCountIgnored = true)
    public static class ProductRecord extends TransferRecord {
    }

    @TransferObject(objectType = "Payment", tableName = "SCN_PAYMENT")
    public static class PaymentRecord extends TransferRecord {
    }

    @TransferObject(objectType = "Logistics", tableName = "SCN_LOGISTICS")
    public static class LogisticsRecord extends TransferRecord {
    }

    @TransferObject(
            objectType = "Customer",
            tableName = "SCN_CUSTOMER",
            duplicateKeyAsSuccess = true,
            sharedCleanCountIgnored = true)
    public static class CustomerRecord extends TransferRecord {
    }

    @TransferObject(objectType = "OrderLink", tableName = "SCN_ORDER_LINK")
    public static class OrderLinkRecord extends TransferRecord {
        public Long getRelatedOrderId() {
            return getLong("RELATED_ORDER_ID");
        }
    }
}

/** 显式开启 Cleaner 的历史订单转储定义。 */
final class CleanHistoryOrderTransferDefinition extends HistoryOrderTransferDefinition {

    @Override
    public boolean cleanEnabled() {
        return true;
    }
}
