# 第一期开源编程模型

KKCoca Transfer 第一期开源 API 只开放业务接入所需的最小模型。应用负责定义“转储什么”，框架负责范围分批、关系执行、账本、重试恢复和最终收敛。

## 第一期稳定 API 白名单

普通业务代码只依赖以下类型：

发布 JAR 同时携带机器可读清单 `META-INF/kkcoca-transfer-public-api.txt`。
该清单是发布物和外部消费者的 API 事实源；架构测试同时冻结当前发行基线，防止清单被静默缩减。

```text
io.kkcoca.transfer
├── TransferEngine
├── TransferInstance
├── TransferRequest
├── TransferScheduler
├── EngineState
├── WindowTaskStarter
└── DispatchCompletionListener

io.kkcoca.transfer.definition
├── TransferObject
├── TransferRecord
├── TransferObjectDefinition
├── TransferObjectRelation
├── TransferObjectFilter
├── TransferFilterOperator
└── CleanMode

io.kkcoca.transfer.dto
└── TaskExecuteResult

io.kkcoca.transfer.window
└── TimeWindow

io.kkcoca.transfer.control.enums
└── TaskStatus
```

以下机器可读文档块必须与发布清单完全一致，包含公开签名中出现的嵌套类型：

<!-- kkcoca-public-api:start -->
io.kkcoca.transfer.TransferEngine
io.kkcoca.transfer.TransferInstance
io.kkcoca.transfer.TransferRequest
io.kkcoca.transfer.TransferScheduler
io.kkcoca.transfer.EngineState
io.kkcoca.transfer.WindowTaskStarter
io.kkcoca.transfer.DispatchCompletionListener
io.kkcoca.transfer.definition.TransferRecord
io.kkcoca.transfer.definition.TransferObject
io.kkcoca.transfer.definition.TransferObject$Filter
io.kkcoca.transfer.definition.TransferObjectDefinition
io.kkcoca.transfer.definition.TransferObjectRelation
io.kkcoca.transfer.definition.TransferObjectRelation$ChildRelation
io.kkcoca.transfer.definition.TransferObjectRelation$RecursiveRelation
io.kkcoca.transfer.definition.TransferObjectFilter
io.kkcoca.transfer.definition.TransferFilterOperator
io.kkcoca.transfer.definition.CleanMode
io.kkcoca.transfer.dto.TaskExecuteResult
io.kkcoca.transfer.window.TimeWindow
io.kkcoca.transfer.control.enums.TaskStatus
<!-- kkcoca-public-api:end -->

`io.kkcoca.transfer.internal`、`control`、`producer`、`task` 和 `stage` 下的类型不是第一期业务 SPI。它们即使因框架内部装配而保持 Java `public`，也不构成兼容性承诺，业务代码不应直接注入或调用。

`DatabaseConnectionManager` 和 `TargetDatabaseInitializer` 只服务动态数据源或目标结构生命周期等高级宿主集成，不属于普通业务定义入口。

## TransferInstance

业务实现一个 Spring Bean：

```java
public abstract class TransferInstance {
    public abstract String key();
    public abstract TransferObjectDefinition rootDefinition();
    public abstract TransferObjectRelation definitionRelation();
    public boolean cleanEnabled() { return false; }
    public String buildRootIdSql(TransferRequest request) { ... }
    public Map<String, Object> buildRootIdParameters(TransferRequest request) { ... }
}
```

约束：

- `key()` 在应用内唯一；
- 关系根节点必须与 `rootDefinition()` 一致；
- 根范围 SQL 第一列必须是可转换为 `Long` 的主对象 ID；
- 范围 SQL 使用命名参数和稳定排序；
- 定义由代码决定，不单独建立定义版本。

## TransferObjectDefinition

```java
@TransferObject(
    objectType = "Order",
    tableName = "T_ORDER",
    duplicateKeyAsSuccess = true,
    indexLifecycleManaged = true,
    cleanMode = CleanMode.INLINE
)
public class OrderRecord extends TransferRecord {
}
```

```java
TransferObjectDefinition order =
        TransferObjectDefinition.from(OrderRecord.class);
```

对象定义描述表映射、固定过滤条件、幂等写入和 Cleaner 执行策略。关系取值由关系 DSL 的方法引用定义，不需要维护第二套字段提取清单。

## TransferObjectRelation

关系 DSL 支持：

- `relation(root)`：创建包含主对象的完整关系；
- `children(child, parentValueResolver, childFilterColumn)`：绑定子对象，第三个参数为子对象真实数据库过滤列名；
- `end()`：结束当前子对象并返回父节点；
- `recursive(ancestor, currentValueResolver, ancestorFilterColumn)`：递归回到当前路径中的祖先对象，第三个参数为祖先对象真实数据库过滤列名；
- `skipClean()`：当前关系对象不同步删除源端。

过滤列参数属于数据库契约，必须传入目标对象表中的真实列名，例如 `ORDER_ID`、`PROCESS_ID` 或历史表中的非规范列 `CASEID`。框架不执行属性名到列名的命名转换；方法引用只负责从父记录或当前记录中取出过滤值。

多级关系：

```java
return relation(ORDER)
        .children(ORDER_ITEM, OrderRecord::getId, "ORDER_ID")
            .children(PRODUCT, OrderItemRecord::getProductId, "ID")
            .end()
        .end();
```

递归关系：

```java
return relation(SUMMARY)
        .children(SUBPROCESS, SummaryRecord::getProcessId, "MAIN_PROCESS_ID")
            .recursive(SUMMARY, SubprocessRecord::getProcessId, "PROCESS_ID")
        .end();
```

框架负责关系值传播、去重、递归 visited、Item 落账和失败收敛，不推断数据库外键。

## TransferRequest

`TransferRequest` 包含：

- `transferKey`：选择 `TransferInstance`；
- `taskName`：本次 Task 名称；
- `batchSize`：可选根 ID Batch 大小；
- `parameters`：完全由业务定义的范围参数。

定义与请求必须区分：定义描述长期存在的业务规则，请求描述一次执行范围。

## TransferEngine

```java
TaskExecuteResult result = transferEngine.createTask(request);
```

第一期公开：

- 创建 Task 和 Batch 账本（空范围为零批次 DONE）；
- 查询后台调度循环是否运行（`isDispatchRunning`）；
- 查询是否存在活跃批次（`hasActiveBatches`）。

`TaskExecuteResult` 由 `io.kkcoca.transfer.dto` 提供，承载任务 ID、批次计数和任务状态。

第一期不把 `TaskEngine`、Reader、Writer、Verifier、Cleaner、Registry、Batch/Item DAO 和数据库调度组件作为普通业务 SPI。框架提供默认实现，避免用户重新建设一套 Spring Batch 式执行控制层。用户自定义 `TransferEngine` 时只替换公开门面，内部 Engine 继续装配；用户自定义 `TaskEngine` 时，整套默认 Engine 自动配置退让。

## 能力边界

需要下列能力时，应先评估是否属于 KKCoca Transfer：

- 单表或 SQL 查询结果同步：优先 DataX；
- 通用批处理 Job/Step：优先 Spring Batch；
- 分布式多源数据集成：优先 SeaTunnel；
- 实时 CDC：使用专用 CDC 工具。

KKCoca Transfer 聚焦应用内部以主对象为范围和恢复边界的关联级联转储。
