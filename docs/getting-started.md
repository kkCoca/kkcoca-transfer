# 快速开始

本指南展示 KKCoca Transfer 第一期开源 API 的最小 Spring Boot 接入方式：定义业务对象、声明完整关系、创建 Task 并跟踪调度执行状态。

如果希望先查看完整业务对象示例，可直接阅读：

- [历史订单转储定义](../src/test/java/io/kkcoca/transfer/scenario/order/HistoryOrderTransferDefinition.java)
- [跨进程断点恢复场景测试](../src/test/java/io/kkcoca/transfer/scenario/recovery/ProcessRestartRecoveryScenarioTest.java)

示例覆盖订单、明细、商品、支付、物流、共享客户和递归关联订单。测试中的断点准备与恢复断言只服务框架验证，不属于用户编程模型。

## 1. 引入依赖

```xml
<dependency>
    <groupId>io.github.kkcoca</groupId>
    <artifactId>kkcoca-transfer</artifactId>
    <version>1.0.2</version>
</dependency>
```

JDBC 驱动由宿主根据源库和目标库自行提供。

## 2. 提供两个命名数据源

```java
@Bean(name = "sourceDataSource")
DataSource sourceDataSource() {
    return sourceProperties().initializeDataSourceBuilder().build();
}

@Bean(name = "targetDataSource")
DataSource targetDataSource() {
    return targetProperties().initializeDataSourceBuilder().build();
}
```

只有 `sourceDataSource` 和 `targetDataSource` 同时存在时，Engine 自动配置才生效。使用默认固定双数据源连接管理器时，框架会自动准备控制账本、激活数据库运行态并恢复未完成 Task。

宿主自定义 `DatabaseConnectionManager` 时，连接切换与数据库运行态激活由宿主负责；这是动态数据源场景，不属于最小接入路径。

## 3. 定义转储对象

```java
@TransferObject(objectType = "Order", tableName = "T_ORDER")
public class OrderRecord extends TransferRecord {

    public Long getCustomerId() {
        return getLong("CUSTOMER_ID");
    }
}

@TransferObject(objectType = "OrderItem", tableName = "T_ORDER_ITEM")
public class OrderItemRecord extends TransferRecord {

    public Long getProductId() {
        return getLong("PRODUCT_ID");
    }
}
```

对象定义由代码生成：

```java
private static final TransferObjectDefinition<OrderRecord> ORDER =
        TransferObjectDefinition.from(OrderRecord.class);
private static final TransferObjectDefinition<OrderItemRecord> ORDER_ITEM =
        TransferObjectDefinition.from(OrderItemRecord.class);
```

用户不需要注册 Reader、Writer、Consumer 或 Registry。默认 Reader、Writer、Verifier 和 Cleaner 执行能力由框架装配。

## 4. 定义完整业务对象关系和范围

```java
@Component
public final class OrderTransferInstance extends TransferInstance<OrderRecord> {

    @Override
    public String key() {
        return "orders";
    }

    @Override
    public TransferObjectDefinition<OrderRecord> rootDefinition() {
        return ORDER;
    }

    @Override
    public TransferObjectRelation<OrderRecord, Void> definitionRelation() {
        return TransferObjectRelation.relation(ORDER)
                .children(ORDER_ITEM, OrderRecord::getId, "ORDER_ID")
                .end();
    }

    @Override
    public String buildRootIdSql(TransferRequest request) {
        return "select ID from T_ORDER "
                + "where STATUS='DONE' and COMPLETED_AT < :cutoff order by ID";
    }

    @Override
    public Map<String, Object> buildRootIdParameters(TransferRequest request) {
        return Collections.singletonMap(
                "cutoff", request.parameter("cutoff", Date.class));
    }
}
```

`TransferInstance` 是代码级转储定义，`TransferRequest` 是一次运行请求。范围可以随请求参数变化，但已经创建的 Task 会把根 ID 固定为持久化 Batch，后续恢复不会重新解释业务范围。

`children()` 和 `recursive()` 的第三个参数必须显式填写子对象或递归目标对象的真实数据库过滤列名，例如 `ORDER_ID`、`ID`。框架不根据 Java 属性名推导列名，以兼容不遵循驼峰/下划线规范的历史表。

按第 3 步为 Product、Payment、Logistics、Customer 和 OrderLink 创建 Record 与 Definition 常量后，完整订单聚合可以继续声明多级、共享和递归关系：

```java
TransferObjectRelation<OrderRecord, Void> root =
        TransferObjectRelation.relation(ORDER);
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
```

其中 Product 和 Customer 可以被多个订单共享，`recursive()` 会回到当前路径中的 Order 祖先定义。框架负责关系值传播、按对象定义应用共享对象幂等策略、递归 visited、Item 落账和失败收敛；完整对象类及定义见本页开头的可执行场景。

共享对象或可能在 Sync 重试中再次写入的对象，应具有稳定主键/唯一约束，并按业务语义显式启用重复键成功策略：

```java
@TransferObject(
        objectType = "Product",
        tableName = "T_PRODUCT",
        duplicateKeyAsSuccess = true)
public class ProductRecord extends TransferRecord {
}
```

该策略只把数据库明确识别的重复键视为成功，不会吞掉其他约束、结构或连接异常。它不会比较或更新目标端已经存在的行；只有当业务能够确认同键目标数据等价或可接受时，才应启用该策略。稳定唯一键本身不等于业务内容幂等。

## 5. 创建 Task

推荐调用：

```java
@Autowired
private TransferEngine transferEngine;

public Long start(Date endTime) {
    TransferRequest request = new TransferRequest();
    request.setTransferKey("orders");
    request.setTaskName("历史订单转储");
    request.setBatchSize(500);
    request.parameter("cutoff", endTime);
    return transferEngine.createTask(request).getTaskId();
}
```

业务判断（`TaskExecuteResult` 由 `io.kkcoca.transfer.dto` 提供）：

```java
TaskExecuteResult result = transferEngine.createTask(request);
if (result.hasFailure()) {
    // 创建失败：查看 result.getFailReason()
} else if (result.isEmptyTask()) {
    // 空范围：零批次，Task 直接 DONE
} else {
    // 创建成功：Task 为 READY，由后台调度器异步执行
    // result.getTaskId()、result.getTotalBatchCount() 可用于宿主日志与映射
}
```

`createTask()` 会同步完成主对象范围发现和 Task/Batch 账本持久化，随后由后台调度器异步执行。因此它是“Task 执行异步”，不承诺方法调用返回时 Task 已完成。宿主可通过 `TransferScheduler.scheduleImmediateDispatch()` 主动触发一次立即调度，并用 `isDispatchRunning()`、`hasActiveBatches()` 判断 Engine 是否仍在执行。

## 6. 自动重试与阶段恢复

业务不需要编写重试循环，也不需要调用内部 Task、Batch 或 DAO 接口。Engine 根据持久化控制账本和 `datatransfer.engine.max-retry-count` 自动处理执行阶段的可重试失败。

恢复从最近已经提交的阶段继续：

| 失败阶段 | 恢复位置 | 不会重复执行 |
| --- | --- | --- |
| Sync | `READY/RUNNING` | 重新执行当前 Batch；跨库提交窗口由稳定唯一约束和对象幂等策略收敛 |
| Verify | `SYNC_DONE` | Reader/Writer |
| Inline Cleaner | `SYNC_DONE` | Reader/Writer |
| Scheduled Cleaner | `VERIFY_DONE` | Reader/Writer、已通过的 Verify |

公开恢复场景测试会让一个进程把 Batch 持久化为 `SYNC_DONE` 断点，另一个全新 JVM 重新发现该断点并从持久化阶段继续；同一进程内 `FAILED/VERIFY` 回到 `SYNC_DONE` 重试、超时 `SYNC_DONE` 重新领取等规则由 BatchQueue 与控制 DAO 测试验证。完整机制见[架构与恢复模型](architecture.md)。

源库账本事务和目标库写事务不是 XA 全局事务。目标端提交成功、源端账本提交失败时，恢复可能再次执行 Writer，因此 KKCoca Transfer 提供的是至少一次执行与幂等收敛模型，不承诺跨数据源恰好一次提交。

自动重试期间 Task 保持 `RUNNING` 状态。只有全部 Batch 成功收敛或重试达到终止条件后，Task 才进入终态。

## 7. Cleaner 默认安全策略

源端清理默认关闭：

```java
@Override
public boolean cleanEnabled() {
    return true;
}
```

只有业务显式返回 `true` 才会清理源端。某个关联对象只同步、不清理时：

```java
return relation(ORDER)
        .children(CUSTOMER, OrderRecord::getCustomerId, "ID")
        .skipClean()
        .end();
```

首次接入必须保持默认关闭，完成目标写入、失败恢复和删除边界验证后再开启。

## 8. 上线前检查

- `TransferRequest.transferKey` 与 `TransferInstance.key()` 完全一致；
- 根 ID SQL 使用参数绑定和稳定排序；
- 目标业务表已经准备完成；
- 多实例使用不同的 `datatransfer.engine.id-worker`；
- 开启 Cleaner 前完成真实数据库删除边界与恢复验证；
- 使用目标数据库版本和 JDBC 驱动完成 Smoke。
