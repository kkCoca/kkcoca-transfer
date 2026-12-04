# KKCoca Transfer

> 以主对象为边界，级联转储完整关联数据。

KKCoca Transfer 是一个面向应用开发者、原生嵌入 Spring Boot 的主对象驱动的关联数据转储框架。

它根据应用定义的业务条件选择主对象，将离散主对象划分为持久化、可恢复的 Transfer Batch，并以主对象为边界，沿业务关系级联编排分布在多张表中的关联对象，统一完成读取、写入、校验和源端清理。

框架借鉴 Spring Batch 的 Partition、Step、Reader/Writer 和任务恢复思想，参考 DataX 的数据搬运模型，通过增强型 Task/Batch/Item 控制账本、阶段断点恢复、可恢复 Cleaner 和多数据库适配，帮助应用开发者构建复杂、可靠的数据转储能力。

这里的“级联”指宿主按业务关系编排主对象、子对象、共享对象和递归对象，不是数据库外键的 `CASCADE` 操作；“转储”覆盖 Writer 后的 Verify 和 Cleaner，也不表示实时或双向同步。

## 主对象驱动与关联级联

传统数据同步工具通常以表或查询范围为处理边界。KKCoca Transfer 首先确定业务主对象，再围绕主对象处理完整关联数据集合：

```text
业务过滤条件
例如：创建时间早于两年前
        │
        ▼
主对象 ID 流式查询
        │
        ▼
主对象分区
多个持久化 Transfer Batch
        │
        ▼
沿业务关系级联转储
├── 主对象
├── 一对一关联对象
├── 一对多子对象
├── 共享对象
└── 递归关联对象
        │
        ▼
Verify -> Cleaner -> Task 完成
```

`TransferInstance` 统一声明转储定义标识、主对象、完整对象关系和可选范围 SQL。Engine 内部的 `JdbcRootIdStreamer` 负责安全、流式地发现主对象范围，`ProduceStage` 将主对象 ID 按批次大小物化为稳定 Batch。每个 Batch 保存明确的根 ID 集合，因此支持随机非连续 ID、跨重启恢复和精确范围重试。

## 设计来源与自身增强

| 能力层 | 借鉴来源 | KKCoca Transfer 的实现 |
| --- | --- | --- |
| 批处理控制 | Spring Batch | Task/Batch/Item、Partition、阶段状态、Retry/Restart、owner fencing |
| 数据执行 | DataX | Reader/Writer、数据分片、JDBC 批量读写、多数据库传输 |
| 主对象语义 | KKCoca Transfer | 业务条件选取根对象、离散根 ID Batch、沿业务关系级联编排关联对象 |
| 完成闭环 | KKCoca Transfer | Writer 后继续 Verify 和可恢复 Cleaner，以 Task 状态统一收敛 |
| 数据库治理 | KKCoca Transfer | 方言、LOB、Schema 补齐、参数调优和索引生命周期 |

Spring Batch 和 DataX 是设计思想来源，不是 KKCoca Transfer 的产品定位。框架的核心差异是把通用批处理和数据搬运能力收敛成主对象驱动、沿业务关系级联转储关联数据的专用执行模型。

## 与同类项目的差异

以下对比按 [Spring Batch 5.x Reference](https://docs.spring.io/spring-batch/reference/)、[DataX 3.x 项目文档](https://github.com/alibaba/DataX) 和 [Apache SeaTunnel 2.3.x 文档](https://seatunnel.apache.org/docs/) 的核心执行模型归类。表格比较的是项目默认抽象与主要交付形态，不表示其他项目无法通过自定义 Step、插件或二次开发实现类似能力。

| 对比项 | Spring Batch | DataX | SeaTunnel | KKCoca Transfer |
| --- | --- | --- | --- | --- |
| 项目类型 | 通用批处理框架 | 离线数据同步工具 | 分布式数据集成引擎 | 主对象驱动的关联数据转储框架 |
| 核心执行抽象 | Job/Step/Chunk/Item | Job/Task/Reader/Writer | Source/Transform/Sink/Pipeline | Task/Batch/Item 与主对象 |
| 核心边界 | Job/Step/Chunk/Item | 表、查询、Reader Task | Source Split/Pipeline | 主对象及其关联数据集合 |
| 部署方式 | 嵌入 Java 应用 | 独立进程 | 独立运行时或集群 | 以一个框架 Maven 依赖嵌入 Spring Boot |
| 分区方式 | 项目自定义 Partition | splitPk 或查询范围 | Source Connector Split | 业务条件选取主对象并物化根 ID Batch |
| 恢复状态 | JobRepository | Job/Task Communication | Job/Checkpoint | Task/Batch/Item 转储控制账本 |
| 完成语义 | Job 定义的 Step 完成 | 目标写入完成 | Pipeline 完成 | Reader/Writer/Verify/Cleaner 按 Task 收敛 |
| Cleaner | 可自行开发 Step | 不属于核心模型 | 不属于核心模型 | 一等执行角色，支持分段事务和断点恢复 |
| 数据库能力 | 由应用建设 | 连接器为主 | 连接器为主 | 深度关系型数据库方言与治理 |

选择建议：

- 通用批处理任务：使用 Spring Batch；
- 单表或 SQL 查询结果同步：使用 DataX；
- 分布式多源数据集成：使用 SeaTunnel；
- 实时 CDC：使用 Debezium、Canal 等；
- 按主对象级联转储完整关联数据，并需要 Verify、Cleaner 和阶段恢复：使用 KKCoca Transfer。

## 核心能力

- 主对象范围选择：使用业务条件流式查询根 ID；
- 主对象分区：将离散根 ID 物化为可恢复 Transfer Batch；
- 业务关系级联编排：一个 Batch 沿业务关系驱动多张关联表、共享对象和递归对象；
- 四级控制账本：`DT_TRANSFER_TASK`、`DT_TRANSFER_BATCH`、`DT_TRANSFER_ITEM`、`DT_TRANSFER_INDEX_CONTROL`；
- 阶段断点恢复：Sync、Verify、Inline Cleaner、Scheduled Cleaner 和状态推进失败分别恢复；
- 可恢复 Cleaner：按 Item 范围分批、分事务清理并持久化进度；
- 定义级清理意图：`TransferInstance.cleanEnabled()` 默认关闭，关系节点可用 `skipClean()` 精确排除；
- 多数据库能力：自动识别、方言、Insert-if-absent、LOB、Schema、调优和索引生命周期；
- Spring Boot 2.7 自动配置，Java 8 兼容。

## 完整业务对象示例与场景证据

公开测试提供“历史订单转储”示例来演示第一期完整编程模型，而不是只演示两张表之间的数据复制：

```text
Order
├── OrderItem
│   └── Product       多级关系、共享对象
├── Payment
├── Logistics
├── Customer          共享对象、skipClean
└── OrderLink
    └── recursive Order
```

范围条件选择截止时间前已完成的订单。可复核代码：

- [历史订单转储定义](src/test/java/io/kkcoca/transfer/scenario/order/HistoryOrderTransferDefinition.java)：完整的 `TransferInstance` 示例，声明普通子对象、多级对象、共享对象、`skipClean()` 保留与递归关系，并提供显式开启清理的 `CleanHistoryOrderTransferDefinition` 子类；
- [跨进程断点恢复场景测试](src/test/java/io/kkcoca/transfer/scenario/recovery/ProcessRestartRecoveryScenarioTest.java)：以两个独立 JVM 证明控制账本的 `SYNC_DONE` 断点能跨进程被重新发现，从持久化阶段继续，不重新执行 Sync。

范围发现与分批、Cleaner 边界、Verify 失败重试、超时回收等行为由 `task`、`stage`、`producer`、`control` 等包下的单元与组件测试分别覆盖。测试中的故障注入和账本断言属于框架质量基础设施，不是用户 SPI。业务接入只需要公开的 `TransferInstance`、`TransferRequest`、`TransferEngine`、`TransferScheduler`、`TaskExecuteResult` 及 `definition` 包类型。

## 适用边界

适合：

- 按业务主对象转储完整关联数据；
- 主对象 ID 随机、离散或无法使用连续主键范围切分；
- 一个主对象的数据分布在多张关联表中；
- 关联查询参数需要由前序对象动态派生；
- 存在共享对象、重复对象或递归关系；
- Writer 后需要 Verify 并安全清理源端；
- 任务需要跨服务重启恢复；
- 需要嵌入现有 Spring Boot 应用并深度适配关系型数据库。

不适合：

- 单表或简单 SQL 结果同步；
- 通用 ETL、数据清洗或低代码数据管道；
- 基于 binlog/WAL 的实时 CDC；
- 需要独立分布式数据集成平台的场景；
- 不包含主对象和关联对象语义的整库备份恢复。

## 快速开始

### 1. 引入一个框架依赖

```xml
<dependency>
    <groupId>io.github.kkcoca</groupId>
    <artifactId>kkcoca-transfer</artifactId>
    <version>1.0.2</version>
</dependency>
```

JDBC 驱动由宿主按实际数据库提供。Engine 不发布或传递私有数据库驱动。

### 2. 提供两个命名数据源

- `sourceDataSource`：源端数据源，同时保存 `DT_TRANSFER_*` 控制账本；
- `targetDataSource`：目标端数据源。

只有两个 Bean 同时存在时自动配置才会生效。Engine 会创建 `sourceJdbcTemplate`、`targetJdbcTemplate`、`sourceTransactionManager` 和 `targetTransactionManager`，不会创建或覆盖宿主标准的 `transactionManager`。

### 3. 提供主对象与关联数据扩展

最小接入需要：

- `TransferInstance`：声明唯一标识、主对象、完整对象关系和可选范围 SQL；
- `TransferObjectDefinition`：声明对象、物理表和同步/清理策略；
- `TransferObjectRelation`：用 children、recursive、skipClean 组织完整对象关系。

Engine 会按类型收集 `TransferInstance` Bean，并在启动阶段完成唯一性与根定义校验，不需要用户创建 Consumer、Sync Registry 或关系遍历器。运行时由 `BatchExecutor` 根据 `Batch.module` 定位定义，`BatchExecutor` 按 `definitionRelation()` 执行主对象、children、多级关系和 recursive。

关系定义中的过滤列必须填写子对象或递归目标对象的真实数据库列名。框架不会把 Java 属性名自动转换为下划线列名，因此也能准确处理 `CASEID` 等非规范历史列。

### 4. 排除 Spring Boot Liquibase 自动迁移

Engine 把 Liquibase 作为内部 DDL 与结构补齐库使用，不使用 Spring Boot 启动迁移：

```java
@SpringBootApplication(exclude = LiquibaseAutoConfiguration.class)
public class Application {
}
```

### 5. 使用统一公开入口创建 Task

```java
TransferRequest request = new TransferRequest();
request.setTransferKey("orders");
request.setTaskName("transfer-orders");
request.parameter("endTime", endTime);
request.setBatchSize(500);

TaskExecuteResult result = transferEngine.createTask(request);
```

`createTask()` 同步完成范围发现和 Task/Batch 账本持久化，空范围直接返回零批次 `DONE`；非空范围创建 `READY` 批次后由后台调度器异步执行与恢复。返回的 `TaskExecuteResult`（`io.kkcoca.transfer.dto`）承载任务 ID、批次计数和任务状态，业务用 `isSuccess()`、`hasFailure()`、`getTaskStatus()` 判断结果，不依赖内部状态枚举。调度侧可用 `isDispatchRunning()`、`hasActiveBatches()` 查询后台执行是否仍在进行。完整示例见 [快速开始](docs/getting-started.md)。

## 自动配置与宿主责任

Engine 自动提供：

- Task/Batch/Item 控制账本、状态流转和任务执行引擎；
- 根 ID 批次生产、领取、重试与超时恢复；
- 默认 JDBC Reader/Writer、账本 Verify 和 Cleaner 执行器；
- 数据库识别、方言、结构比较/补齐、调优和索引生命周期服务；
- 默认由 `TargetDatabaseInitializer` 提供目标库版本检查、初始化和升级模板；目标业务表仍由宿主按业务定义准备。

宿主负责：

- 两个命名 `DataSource` 和相应 JDBC 驱动；
- 主对象筛选条件和根 ID 查询；
- 关联对象定义与转储顺序；
- 业务正确性标准、清理权限和清理范围；
- 目标业务表准备；高级宿主可替换 `TargetDatabaseInitializer` 扩展目标库生命周期；
- 通过 `TransferEngine` 触发 Task，并把 taskId 映射到自身 REST、消息或调度入口。

## 重要限制

第一期使用框架内建的 `DefaultVerifier` 补齐 Item 校验账本并推进标准阶段。它不比较源端/目标端业务内容，也不承担额外的业务一致性保证；自定义业务校验尚未作为第一期稳定 SPI 开放，宿主不能把 Task 成功等同于额外的业务一致性证明。

主对象和完整关联关系由业务通过 `TransferInstance.definitionRelation()` 显式定义，框架不会自动推断数据库外键或业务关系。框架统一执行声明的 children、多级关系和 recursive，并负责范围传播、visited、Item 落账和失败收敛。

源端清理必须由业务定义显式覆盖 `TransferInstance.cleanEnabled()` 开启，默认不会删除源端数据。关系节点可用 `skipClean()` 排除当前对象；Engine 在 Item 创建时把最终策略物化为 `NOT_CLEANED` 或 `SKIPPED`，Inline/Scheduled Cleaner 和恢复流程只按账本状态执行。Clean 线程数、事务大小等配置只控制执行参数，不控制业务清理意图。

Engine 不会推断业务表初始化/升级链，也不会自动创建全部目标业务表。默认生命周期假设目标端业务表已经存在；Schema 补齐服务只能在调用方给出明确表范围后执行，并会阻断不安全差异。

## 文档

- [文档总览](docs/README.md)
- [项目定位与同类项目差异](docs/positioning.md)
- [快速开始](docs/getting-started.md)
- [架构与恢复模型](docs/architecture.md)
- [第一期开源编程模型](docs/extension-points.md)
- [Spring Boot 自动配置扩展契约](docs/auto-configuration-contract.md)
- [配置参考](docs/configuration.md)
- [数据库支持](docs/database-support.md)
- [质量与发布](docs/quality-and-release.md)

## 构建

```bash
mvn clean verify
```

该命令执行 Engine 单元/组件测试、任务创建与范围发现场景、自动配置契约、架构边界和发布内容审计。

```text
target/kkcoca-transfer-1.0.2.jar
target/kkcoca-transfer-1.0.2-sources.jar
target/kkcoca-transfer-1.0.2-javadoc.jar
target/site/jacoco/index.html
```

## 发布状态

当前版本为 `1.0.2`，可独立构建和嵌入使用，制品不含 SNAPSHOT。版权主体为 The KKCoca Transfer Authors，POM 已包含项目 URL、SCM 与开发者信息。该版本尚未完成 Maven Central 正式发布；安全漏洞接收渠道、制品签名、Central 发布流程和版本兼容策略确认完成前，不应对外声明已正式开源发布。

## 许可证与社区

项目采用 [Apache License 2.0](LICENSE)，版权归 The KKCoca Transfer Authors 所有，归属信息见 [NOTICE](NOTICE)。

- [贡献指南](CONTRIBUTING.md)
- [安全策略](SECURITY.md)
- [行为准则](CODE_OF_CONDUCT.md)
- [变更记录](CHANGELOG.md)
