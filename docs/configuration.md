# 配置参考

KKCoca Transfer 的技术参数前缀为 `datatransfer.engine`，由 `EngineProperties` 绑定。数据源连接本身由宿主管理，不属于 Engine 配置前缀。

## 完整配置表

| 属性 | 默认值 | 说明 |
| --- | ---: | --- |
| `datatransfer.engine.sync-threads` | `8` | Batch 并行执行线程数；小于 1 时自动配置回退为 1。 |
| `datatransfer.engine.clean-threads` | `8` | 独立 Cleaner 线程数；小于 1 时回退为 1。 |
| `datatransfer.engine.root-batch-size` | `500` | `TransferRequest.batchSize` 未指定时的根对象批次大小，同时作为根范围 JDBC 默认 fetchSize。 |
| `datatransfer.engine.clean-delete-batch-size` | `500` | Cleaner 单条分段删除操作的 ID 数量。 |
| `datatransfer.engine.clean-transaction-size` | `5000` | 一个 Cleaner 事务最多处理的 ID 数量。 |
| `datatransfer.engine.writer-jdbc-batch-size` | `5000` | Writer 内部 `executeBatch` 分片上限；最终值还会受数据库类型和 LOB 能力约束。 |
| `datatransfer.engine.clean-query-timeout-seconds` | `600` | Cleaner SQL 查询超时秒数；配置为小于 1 时使用 JDBC 驱动默认值。 |
| `datatransfer.engine.max-claim-count` | `8` | BatchClaimService 一次最多领取的批次数；有效值自动限制为不超过 `sync-threads`。 |
| `datatransfer.engine.max-retry-count` | `3` | Sync、Verify、Clean、Inline Clean 和状态推进失败的最大自动重试次数。生产期 Task/Batch 创建失败不会作为执行阶段自动重试。 |
| `datatransfer.engine.running-timeout-minutes` | `60` | RUNNING owner 超时阈值，同时用于批次执行超时和 Cleaner 超时恢复。 |
| `datatransfer.engine.id-worker` | `1` | 控制账本 ID 的 worker 编号，合法范围 `0..1023`；多实例必须唯一。 |
| `datatransfer.engine.window-shutdown-buffer-minutes` | `10` | 兼容保留参数；当前 Engine 自动配置尚未消费该值，不应依赖它控制窗口关闭。 |
| `datatransfer.engine.tail-clean-concurrency.<object>` | 定义值或 `1` | 覆盖指定 objectType 在 Cleaner 收尾阶段的表级并行度；key 比较忽略大小写以及 `-`、`_`、`.`。 |

## 推荐起步配置

```properties
datatransfer.engine.sync-threads=4
datatransfer.engine.clean-threads=2
datatransfer.engine.root-batch-size=500
datatransfer.engine.writer-jdbc-batch-size=1000
datatransfer.engine.clean-delete-batch-size=500
datatransfer.engine.clean-transaction-size=5000
datatransfer.engine.clean-query-timeout-seconds=600
datatransfer.engine.max-claim-count=4
datatransfer.engine.max-retry-count=3
datatransfer.engine.running-timeout-minutes=60
datatransfer.engine.id-worker=${TRANSFER_ID_WORKER:1}
```

`transferKey` 不是 Engine 技术配置。宿主应用必须从代码级 `TransferInstance.key()` 明确选择业务转储定义，并在创建 `TransferRequest` 时设置 `transferKey`；禁止依赖配置文件重复声明或按注册顺序隐式选择定义。

是否清理源端数据不是运行参数，而是转储定义的一部分。`TransferInstance.cleanEnabled()` 默认返回 `false`；只有业务定义显式覆盖为 `true`，对应 Task 创建的 Item 才会进入 Cleaner。需要保留源端数据的关系节点使用 `TransferObjectRelation.skipClean()` 排除。`EngineProperties` 中的 Clean 参数只控制已经参与清理的 Item 如何并发、分段和恢复，不表达业务清理意图。

旧配置项 `datatransfer.engine.clean-enabled` 已移除，不再参与绑定或执行判断。原来通过该配置开启或关闭 Cleaner 的宿主，需要改为覆盖 `TransferInstance.cleanEnabled()`；关系级排除改用 `skipClean()`。

首次接入应保持 `TransferInstance` 默认不清理，先验证主对象 Partition、Reader/Writer、账本和业务 Verify；确认删除边界后再由代码显式开启。Cleaner 是删除源端数据的高风险动作，不能通过部署配置临时开启。

## 对象级 Cleaner 并行度

同步对象可以声明：

```java
@TransferObject(
    objectType = "OrderDetail",
    tableName = "T_ORDER_DETAIL",
    cleanMode = CleanMode.TABLE_SCHEDULED,
    cleanConcurrency = 2
)
public class OrderDetailRecord extends TransferRecord {
}
```

运行时可覆盖：

```properties
datatransfer.engine.tail-clean-concurrency.order-detail=4
```

覆盖只改变同一对象在尾段 Cleaner 的分组并行度，不改变总 `clean-threads`。设置过高会增加源端锁、日志、连接池和 IO 压力，应以真实数据库回归结果为依据。

## 数据源与连接池

Engine 不绑定固定的数据源配置格式，只消费两个 Bean：

```text
sourceDataSource
targetDataSource
```

宿主可以使用 HikariCP、容器数据源、动态数据源或隔离驱动，但必须保证：

- `DataSource.getConnection()` 可以返回有效 JDBC metadata；
- 两个 DataSource 的数据库类型可被自动识别；
- 连接池容量覆盖 Reader/Writer、Cleaner、控制账本和主对象查询并发；
- 连接刷新时通过 `DatabaseRuntime` 统一切换和恢复，不绕过运行期状态。

数据库账号、密码、token 和私有驱动地址不应进入 README、日志、证据目录或公开制品。

## 调优原则

- `root-batch-size` 控制主对象 Partition 边界，不等同于单表 JDBC batch；
- `writer-jdbc-batch-size` 会被数据库专项上限再次切分，GBase 的 LOB batch 更保守；
- `sync-threads` 不应超过数据库连接池和目标端写能力；
- `running-timeout-minutes` 必须大于正常最大批次耗时，否则会触发 owner fencing；
- 多实例的 `id-worker` 冲突会产生控制记录 ID 风险，必须由部署系统分配；
- 参数调整需要在同一数据画像、同一数据库现场下做 A/B 验证，不能只比较不同环境的墙钟时间。
