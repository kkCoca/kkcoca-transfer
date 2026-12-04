# 项目定位与同类项目差异

## 正式定位

> KKCoca Transfer 是一个面向应用开发者、原生嵌入 Spring Boot 的主对象驱动的关联数据转储框架。它根据业务条件选择主对象，将离散主对象划分为持久化、可恢复的 Transfer Batch，并以主对象为边界，沿业务关系级联编排关联对象的读取、写入、校验和源端清理。
>
> 框架借鉴 Spring Batch 的 Partition、Step、Reader/Writer 和任务恢复思想，参考 DataX 的数据搬运模型，通过增强型 Task/Batch/Item 控制账本、阶段断点恢复、可恢复 Cleaner 和多数据库适配，帮助应用开发者构建复杂、可靠的数据转储能力。

核心定位词：

> 主对象驱动的关联数据转储框架。

宣传语：

> 以主对象为边界，级联转储完整关联数据。

英文定位：

> A Spring Boot-native framework for root-object-driven transfer of related data.

## 目标用户

KKCoca Transfer 面向需要在现有应用内建设数据转储能力的 Spring Boot 开发者，而不是以独立数据平台为主要交付形态的数据运维人员。

典型需求包括：

- 使用 Java API、Spring Bean 和业务代码定义转储逻辑；
- 根据业务条件选择待转储主对象；
- 沿业务关系级联处理分布在多张表中的完整关联数据；
- Writer 后继续执行 Verify 和 Cleaner；
- 对长时间 Task 进行追踪、重试和跨重启恢复；
- 深度适配多种关系型数据库。

## 主对象驱动与关联级联

主对象驱动是指：Task 首先选择一批业务主对象 ID，再以这些主对象为 Partition 边界，沿应用定义的业务关系级联处理相关数据。

```text
Transfer Scope
业务条件，例如创建时间早于两年前
        │
        ▼
Root Object Selection
流式选择符合条件的主对象 ID
        │
        ▼
Root Partitioning
将离散根 ID 物化为多个 Transfer Batch
        │
        ▼
Related Data Transfer Along Business Relationships
读取并写入主对象、子对象、共享对象和递归对象
        │
        ▼
Verify -> Cleaner -> Task 完成
```

这里的“级联”是业务执行语义：宿主通过 `TransferInstance.definitionRelation()` 声明包括主对象在内的完整对象关系，框架统一执行主对象、children、多级关系、共享对象和 recursive，并负责账本、范围传播、失败收敛与阶段恢复。它不是数据库外键的 `CASCADE` 操作，也不意味着实时或双向同步。

这与按单表、主键连续范围或查询结果同步数据的工具不同。KKCoca Transfer 的稳定处理边界是业务主对象及其完整关联数据集合。

## 设计来源

### Spring Batch 思想

| Spring Batch 概念 | KKCoca Transfer 对应能力 |
| --- | --- |
| Job Parameters | `TransferRequest` 中的 transferKey、应用参数和 batchSize |
| Job/Partition Definition | `TransferInstance` 中的主对象、完整关系和范围 SQL |
| Partitioner | `JdbcRootIdStreamer + ProduceStage` |
| Partition Metadata | `BatchControl` |
| Partition / Step Execution | `BatchExecutor` |
| ItemReader / ItemWriter | `SyncReader / SyncWriter` |
| JobRepository | Task/Batch/Item 控制账本 |
| Retry / Restart | 失败阶段重试与断点恢复 |

KKCoca Transfer 没有把 Spring Batch 作为运行依赖，而是将这些通用批处理思想收敛成主对象驱动、沿业务关系级联转储关联数据的专用语义。

### DataX 思想

KKCoca Transfer 参考 DataX 的 Reader/Writer、数据分片、批量传输和多数据库适配思想，但不以单表同步、JSON 作业配置和通用连接器数量为核心目标。

数据搬运只是 Task 的中间阶段。KKCoca Transfer 还维护主对象 Batch、关联对象 Item、Verify 状态和可恢复 Cleaner。

## 自身核心增强

### 主对象 Partition

- 使用业务条件而不是单表 splitPk 确定范围；
- 支持随机、离散根 ID；
- Batch 持久化明确根 ID 集合；
- 重试时复用同一范围；
- 一个 Batch 驱动多张关联表。

### 增强型控制账本

```text
Task
└── Batch
    └── Item
```

账本不仅记录任务是否成功，还记录：

- 每个 Batch 包含哪些主对象；
- 每个关联对象处理了什么范围；
- Reader/Writer 数量；
- Verify 和 Cleaner 状态；
- 失败阶段、owner、重试次数和清理进度。

### 可恢复 Cleaner

Cleaner 与 Reader/Writer 一样是一等执行角色：

- 根据 Item 账本确定源端清理范围；
- 支持分批和分事务清理；
- 持久化 `cleanCount`、`cleanOffset` 和状态；
- Cleaner 失败不重复 Writer：Inline Cleaner 从 `SYNC_DONE` 恢复并重新经过 Verify，Scheduled Cleaner 从 `VERIFY_DONE` 恢复；
- Cleaner 结果参与 Batch 和 Task 收敛。

### 多数据库治理

- 数据库自动识别和运行期方言；
- JDBC batch、LOB 和 Insert-if-absent；
- Schema 比较与非破坏性补齐；
- 数据库参数调优；
- 索引 Prepare/Restore 生命周期。

## 综合差异

以下对比按 [Spring Batch 5.x Reference](https://docs.spring.io/spring-batch/reference/)、[DataX 3.x 项目文档](https://github.com/alibaba/DataX) 和 [Apache SeaTunnel 2.3.x 文档](https://seatunnel.apache.org/docs/) 的核心执行模型归类。这里比较的是默认抽象和主要交付形态，不表示其他项目无法通过扩展或二次开发实现主对象转储。

| 对比项 | Spring Batch | DataX | SeaTunnel | KKCoca Transfer |
| --- | --- | --- | --- | --- |
| 类型 | 通用批处理框架 | 离线数据同步工具 | 分布式数据集成引擎 | 主对象驱动的关联数据转储框架 |
| 核心执行抽象 | Job/Step/Chunk/Item | Job/Task/Reader/Writer | Source/Transform/Sink/Pipeline | Task/Batch/Item 与主对象 |
| 处理边界 | Job/Step/Chunk/Item | 表、查询、Reader Task | Source Split/Pipeline | 主对象及完整关联数据集合 |
| 部署 | 嵌入 Java 应用 | 独立进程 | 独立运行时/集群 | 以一个框架 Maven 依赖嵌入 Spring Boot |
| Partition | 由项目自定义 | splitPk/查询范围 | Source Split | 业务条件选择主对象并物化根 ID Batch |
| 数据执行 | 应用自行实现 | Reader/Writer 插件 | Connector/Pipeline | JDBC Reader/Writer 与业务 Sync |
| 状态 | JobRepository | Job/Task 状态 | Job/Checkpoint | Task/Batch/Item 转储账本 |
| 恢复 | Job/Step/Chunk | 单次 Job Task 重试 | Pipeline/Checkpoint | Reader/Writer/Verify/Cleaner 阶段恢复 |
| Cleaner | 自定义 Step | 非核心能力 | 非核心能力 | 一等执行角色和 Task 完成阶段 |
| 数据库深度 | 由应用建设 | 连接器为主 | 连接器为主 | 方言、LOB、Schema、调优和索引治理 |

## 选型建议

| 场景 | 推荐选择 |
| --- | --- |
| 通用批处理、文件处理、定时计算 | Spring Batch |
| 单表、SQL 查询结果或字段映射同步 | DataX |
| 分布式多源数据集成和统一数据平台 | SeaTunnel |
| 实时 CDC | Debezium、Canal 等 |
| 按主对象沿业务关系级联转储完整关联数据，并需要 Verify、Cleaner 和恢复 | KKCoca Transfer |

其他项目也可以通过二次开发实现主对象转储，但通常需要额外建设业务范围选择、关联对象编排、转储账本、Cleaner 和外部状态映射。KKCoca Transfer 的目标是将这些能力作为框架内建语义，减少应用开发者重复建设。

## 框架边界

KKCoca Transfer 当前不以以下能力为目标：

- 通用单表同步工具；
- 通用 ETL 或低代码数据管道；
- 分布式数据集成平台；
- 实时 CDC；
- 自动推断所有数据库表关系；
- 开箱即用的所有业务一致性规则。

## 当前能力边界

定位已经由现有代码支撑：`TransferInstance`、根 ID Batch、`TransferObjectRelation`、Task/Batch/Item 账本、Verify/Cleaner、阶段恢复和多数据库能力均已存在。普通、多级、共享和递归关系统一由框架执行，用户不需要自行实现批次 Consumer、关系 Registry 或递归 visited。

仍需如实披露：

1. 第一期使用 `DefaultVerifier` 完成账本校验与阶段推进，但不提供额外业务一致性保证；自定义业务校验尚未作为稳定 SPI 开放；
2. Cleaner 是核心能力，其执行范围和是否启用由业务转储定义明确声明；
3. 框架不会自动推断全部业务关系，也不会替应用决定数据正确性；
4. 生产数据库支持仍需按具体数据库版本和 JDBC 驱动完成真实 Smoke。
