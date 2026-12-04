# 架构与恢复模型

KKCoca Transfer 的核心不是按表复制数据，也不是提供一个通用 Job 调度器，而是把“按业务条件选择主对象、沿业务关系级联转储完整关联数据”固化为可追踪、可恢复的 Task 执行模型。

## 总体结构

```text
Spring Boot 宿主
├── sourceDataSource / targetDataSource
├── TransferInstance / TransferRequest
├── TransferObjectDefinition / TransferObjectRelation
├── Verifier / ObjectCleaner
└── Task 触发、监控和外部接口
          │
          ▼
KKCoca Transfer
├── 主对象范围选择与分区
│   └── TransferInstance + JdbcRootIdStreamer + ProduceStage
├── 转储任务运行时
│   └── TaskEngine + BatchQueue + 控制账本
├── 沿业务关系级联执行
│   └── BatchExecutor
│       + SyncReader + DefaultSyncWriter
├── 完成闭环
│   └── Verify + Cleaner
└── 数据库治理
    └── Dialect + Schema + Tuning + Index Lifecycle
          │
          ▼
源端数据库（含控制账本） ──────────────> 目标端数据库
```

框架依赖方向始终指向宿主提供的业务扩展。Engine 不引用产品代码，不推断具体业务表关系，也不包含产品表初始化/升级链和私有 JDBC 驱动。

## 主对象 Partition 模型

一个 Task 首先通过业务条件确定主对象范围，再将主对象物化为稳定 Batch：

```text
TransferRequest
例如 parameters.endTime = 两年前
        │
        ▼
TransferInstance
构建稳定 SQL 和命名参数
        │
        ▼
JdbcRootIdStreamer
流式查询符合条件的主对象 ID
        │
        ▼
ProduceStage
按请求 batchSize 拆分并持久化
        │
        ▼
 Transfer Batch
每个 Batch 保存明确的离散根 ID 集合
```

批次大小优先使用大于 0 的 `TransferRequest.batchSize`，未设置或小于 1 时回退到 `datatransfer.engine.root-batch-size`。

与 Spring Batch 的概念映射：

| KKCoca Transfer | Spring Batch 思想 | 转储语义 |
| --- | --- | --- |
| `TransferRequest` | Job Parameters | transferKey、应用参数、批次大小等本次执行条件 |
| `TransferInstance` | Job Definition + Partitioner 定义 | 声明主对象、完整关系和业务范围 |
| `JdbcRootIdStreamer` | Partitioner 的范围读取 | 安全、流式查询主对象 ID |
| `ProduceStage` | Partition 规划 | 将主对象 ID 物化为多个稳定 Batch |
| `BatchControl` | Partition Execution | 持久化一个分区及其根 ID 集合 |
| `BatchQueue` | Partition Handler | 领取、调度、重试和恢复 Batch |
| `BatchExecutor` | Worker Step | 围绕当前根 ID Batch 执行完整关联数据转储和阶段收敛 |
| `SyncReader/Writer` | ItemReader/Writer | 读取和写入具体关联对象 |

这种 Partition 不依赖连续主键范围，可以处理随机、非连续的 Long ID。Batch 一旦创建，后续重试复用同一根 ID 集合，不重新计算业务范围。

## 四级控制账本

范围查询成功但未找到根对象时，保留零批次 Task，并由 `INIT` 直接转为 `DONE`，不生成 Batch/Item，也不执行写入、校验或源端清理。空范围不是执行失败；SQL 查询、账本写入失败仍按失败处理。调度器触发的空任务在返回成功前恢复临时数据库调优，恢复失败则阻断数据库环境，不伪装成“无数据成功”。定时任务继续等待下一窗口。

| 表 | 粒度 | 主要职责 |
| --- | --- | --- |
| `DT_TRANSFER_TASK` | 一次转储 Task | module、主对象类型、总批次数、成功/失败汇总和最终状态 |
| `DT_TRANSFER_BATCH` | 一组主对象 | 根 ID、owner、领取时间、阶段状态、重试次数和失败阶段 |
| `DT_TRANSFER_ITEM` | 一个关联对象执行单元 | 表名、对象 ID/过滤范围、读写数量、Verify 和 Cleaner 结果 |
| `DT_TRANSFER_INDEX_CONTROL` | 一次索引生命周期 | Prepare/Restore 状态、索引定义和执行结果 |

控制账本位于 `sourceDataSource`。它既是运行状态，也是恢复事实源；进程内队列、线程和 Future 不能替代数据库账本。

## Task 与 Batch 生命周期

Task 主状态：

```text
INIT -> READY -> RUNNING -> DONE
                         -> PARTIAL_FAILED
                         -> FAILED
                         -> STOPPED
```

Batch 标准状态：

```text
READY
  -> RUNNING
  -> SYNC_DONE
  -> VERIFY_DONE
  -> CLEANING        # TABLE_SCHEDULED Cleaner
  -> CLEAN_DONE
  -> DONE
```

Task 的完成标准是所有 Batch 已按转储定义要求的阶段收敛。`TransferInstance.cleanEnabled()` 默认关闭源端清理；显式开启后，未被关系节点 `skipClean()` 排除的 Item 创建为 `NOT_CLEANED`，排除项创建为 `SKIPPED`。清理意图一旦物化进 Item 账本，后续执行和恢复不再依赖可变化的全局开关。

## 沿业务关系级联执行关联对象

1. `TaskEngine` 根据 `TransferRequest.transferKey` 定位 `TransferInstance`；
2. `TransferInstance` 构建本次根范围 SQL 和最终参数，`JdbcRootIdStreamer` 流式查询主对象 ID；
3. `ProduceStage` 创建 Task，并将根 ID 持久化为多个 Batch；
4. Task 进入 `READY`；
5. `TaskEngine` 查询可执行 Task；
6. `BatchQueue` 使用数据库条件更新领取 Batch，写入 `workerId + claimTime`；
7. `BatchExecutor` 根据 `batch.module` 定位 `TransferInstance`；
8. `BatchExecutor` 从持久化根 ID 出发，按 `definitionRelation()` 统一执行主对象、children、多级关系和 recursive；
9. Reader/Writer、Verify 和 Cleaner 分阶段推进 Batch；
10. TaskEngine 根据全部 Batch 当前状态重新对账并形成 Task 终态。

根 ID 使用流式回调而不是一次性加载到内存。`definitionRelation()` 是运行期唯一关系事实；关系执行器负责父记录取值、范围去重、递归 visited、对象写入和 Item 落账。`children()` 与 `recursive()` 中的过滤列是明确的数据库物理列名，框架不会从 Java 属性名推导列名。Task 汇总根据数据库中全部 Batch 的当前终态重新计算，不依赖非幂等的本地增量计数。

## Reader / Writer / Verify / Cleaner

### Reader / Writer

`BatchExecutor` 使用 `TransferObjectDefinition`、`SyncReader` 和 `SyncWriter` 完成：

- 根据当前根 ID 或派生过滤值读取源端关联表；
- 按目标数据库方言和 batch 策略写入目标端；
- 比较读写数量；
- 创建 Item 控制记录。

复杂关系同样由 `BatchExecutor` 按业务显式声明的 `TransferObjectRelation` 执行。框架不会自动推断数据库外键或业务对象关系。

### Verify

Verify 是 Writer 与 Cleaner 之间的控制门。第一期使用 `DefaultVerifier` 补齐账本状态并推进标准阶段，但不比较源端/目标端业务内容，也不提供额外的业务一致性保证。自定义业务校验尚未作为第一期稳定 SPI 开放，因此 Task 成功只表示框架定义的阶段已收敛。

### Cleaner

Cleaner 是 KKCoca Transfer 相对于传统 Reader/Writer 模型的核心增强：

- 是否启用由 `TransferInstance.cleanEnabled()` 明确声明，默认安全关闭；
- 关系节点可以通过 `skipClean()` 只排除当前对象；
- Item 创建时将策略物化为 `NOT_CLEANED` 或 `SKIPPED`；
- 根据 Item 账本确定精确源端范围；
- 支持分批、分事务清理；
- 保存 `cleanCount` 和 `cleanOffset`；
- 支持失败后从清理进度继续；
- 支持 `INLINE` 和 `TABLE_SCHEDULED` 两种模式；
- 清理状态参与 Batch 和 Task 最终结果。

Cleaner 不是普通回调。Writer 已经提交后，Cleaner 失败不能重新执行 Writer：Inline Cleaner 从 `SYNC_DONE` 恢复并重新经过 Verify，Scheduled Cleaner 从 `VERIFY_DONE` 恢复。

## Owner 与并发安全

批次领取和状态更新绑定：

```text
batchId + workerId + claimTime + expectedStatus
```

只有当前 owner 能推进 Batch。多节点并发领取时由数据库 CAS 决定唯一 owner；旧节点、超时线程或重复请求不能覆盖新 owner 的结果。

MySQL `datetime` 可能不保留毫秒，Engine 会按秒归一领取时间，避免数据库精度截断导致 ownership 误判。

## 失败恢复

| 失败位置 | 典型恢复点 | 原因 |
| --- | --- | --- |
| Reader/Writer Sync | `READY/RUNNING` 后重新 Sync | 当前 Batch 重新执行，依赖唯一约束和对象幂等策略收敛跨库提交窗口 |
| Verify 失败 | `SYNC_DONE` | 已提交的目标端写入不应重复执行 |
| Inline Cleaner | `SYNC_DONE` | 继续 Verify 后的 Inline Cleaner |
| Scheduled Cleaner | `VERIFY_DONE` | 已通过 Verify，不重复 Reader/Writer |
| 状态推进 | 最近成功阶段 | 区分业务动作成功与账本更新失败 |

`TASK_CREATE` 和 `BATCH_CREATE` 属于 Partition 生产期失败，不作为普通执行阶段自动重试，保留给调用方或运维处理。

源库控制账本与目标库业务写入分别使用本地事务，不构成 XA 全局事务。执行器先提交目标库事务，再提交源库账本事务；如果目标端已经提交而账本提交失败，后续恢复可能再次执行 Writer。因此 Sync 的保证是至少一次执行：宿主必须为业务对象提供稳定主键/唯一约束，并仅对业务能够确认“同键目标行等价或可接受”的对象显式配置 `duplicateKeyAsSuccess`。该策略只接受数据库明确识别的重复键，不会比较或更新已存在行，也不会把其他约束或连接错误当作成功；稳定唯一键本身不等于业务内容幂等。

### Verify 失败恢复时序

公开历史订单场景通过一次可控的 Verify 瞬时失败验证阶段断点：

```text
Reader / Writer 提交
        │
        ▼
SYNC_DONE
        │
        ▼
Verify 首次失败
        │
        ▼
FAILED / VERIFY
        │  持久化 retryCount、failStage 和 failReason
        ▼
按重试策略重新领取
        │
        ▼
SYNC_DONE
        │  不重新执行 Reader / Writer，不重复创建 Item
        ▼
Verify → CLEAN_DONE → DONE
```

公开恢复场景测试以两个独立 JVM 验证跨进程断点：第一个进程把 Batch 持久化为 `SYNC_DONE` 断点后退出，全新 JVM 重新发现该断点（`RECOVERABLE`）并可从持久化阶段继续，不重新执行 Reader/Writer。完整代码见[跨进程断点恢复场景测试](../src/test/java/io/kkcoca/transfer/scenario/recovery/ProcessRestartRecoveryScenarioTest.java)。

同一进程内的瞬时失败和进程重启使用同一套数据库恢复事实，但触发方式不同：

- 同一进程内，调度循环可以立即重新领取 `FAILED` 的可重试 Batch；
- 进程重启后，内存线程和 Future 已不存在，新节点根据控制账本重新发现 `FAILED` 或超时中间态，再从持久化阶段继续；
- `FAILED/VERIFY` 恢复到 `SYNC_DONE`、超时 `SYNC_DONE` 重新领取等规则由 BatchQueue 与控制 DAO 测试分别验证。

因此，公开场景测试直接证明的是跨进程断点重新发现与继续；进程内阶段失败自动恢复由上述 BatchQueue 与控制 DAO 测试验证。进程重启恢复还依赖超时阈值、owner fencing 和新节点重新发现机制，不能把两者简化为同一种内存重试。

## 超时 fencing

当 RUNNING 时间超过 `running-timeout-minutes`：

1. 等待方取消对应 Future；
2. 使用原 owner 做数据库 CAS，将超时 Batch 标记为失败；
3. 后续节点按重试策略重新领取；
4. 即使旧线程没有立即物理退出，也不能使用旧 owner 推进账本。

Future 被取消不代表业务线程已经退出。TaskEngine 还维护真实活动执行计数，超时批次的执行线程退出前不会进入数据库调优恢复或最终 Cleaner 收尾阶段。

## 数据库运行期

`DatabaseRuntime` 负责连接激活、控制表初始化、目标端准备、调度前调优和调优恢复。固定双数据源宿主可以直接使用 `ControlTableInitializer`；需要运行期连接切换和产品数据库生命周期时，应通过 `DatabaseRuntime` 统一编排。

默认 `TargetDatabaseInitializer` 提供目标库版本检查、显式初始化和升级模板；目标业务表仍由宿主准备。宿主可通过自动配置扩展契约替换该初始化器。该职责只描述目标端结构生命周期，不把 KKCoca Transfer 限定为历史归档工具。

`TargetSchemaSupplementService` 只在调用方给出明确表范围后比较源端与目标端逻辑结构。安全差异可以应用；删除列、危险类型变化等不安全差异不会被静默执行。

## 框架与宿主应用边界

| 层级 | 职责 |
| --- | --- |
| KKCoca Transfer | 主对象 Partition、关联数据执行、控制账本、Verify/Cleaner 骨架、恢复与数据库适配 |
| 宿主应用 | 提供数据源、业务范围、对象关系、真实 Verify、清理规则和业务表生命周期 |
| 业务模块 | 通过 `TransferInstance` 定义主对象、关联关系、动态参数和范围 SQL |

历史归档、冷热分离和源库减负都可以是宿主应用的业务目标；KKCoca Transfer 的稳定职责是按主对象边界可靠执行关联数据转储。

## 设计原则

- 主对象是 Partition 和关联数据转储的稳定边界；
- 数据库账本是恢复事实源，内存状态只是加速手段；
- Writer、Verify 和 Cleaner 的已提交阶段分别恢复，避免重复写入和重复清理；
- Cleaner 是一等执行阶段，并由 Item 账本限定范围；
- 业务一致性由宿主定义，框架不伪造通用正确性；
- 数据库差异先归一化、再比较、最后只执行安全变更；
- 产品能力通过端口扩展，不进入面向开源发布的 Engine。
