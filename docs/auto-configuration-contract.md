# Spring Boot 自动配置扩展契约

KKCoca Transfer 的第一原则是让应用开发者只定义“转储什么”，而不是重新装配一套批处理执行链。因此，Java 类型为 `public` 或对象被注册为 Spring Bean，并不等于它是业务扩展点。

本页冻结 0.x 自动配置的真实契约。机器可读版本随 JAR 发布：

```text
META-INF/kkcoca-transfer-extension-contract.txt
```

以下机器块必须与发布资源完全一致，由架构测试强制校验：

<!-- kkcoca-extension-contract:start -->
aggregate|io.kkcoca.transfer.TransferInstance|business-definition|All application TransferInstance beans are collected by key; duplicate keys fail startup.
replace|io.kkcoca.transfer.TransferEngine|public-facade|A user bean replaces only the default facade; the internal execution chain remains auto-configured.
replace-whole|io.kkcoca.transfer.task.TaskEngine|engine|A user TaskEngine makes the root auto-configuration back off; the user owns the complete engine chain.
replace|io.kkcoca.transfer.database.connection.DatabaseConnectionManager|advanced-database|A user manager replaces ExternalDataSourceConnectionManager; external-data-source startup initialization is no longer auto-configured.
replace|io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer|advanced-database|A user initializer replaces the default target initializer and owns target preparation semantics.
replace-by-name|org.springframework.jdbc.core.JdbcTemplate|database-infrastructure|sourceJdbcTemplate and targetJdbcTemplate may be supplied by name; both names are required by the default chain.
replace-by-name|org.springframework.transaction.PlatformTransactionManager|database-infrastructure|sourceTransactionManager and targetTransactionManager may be supplied by name; both names are required by the default chain.
aggregate|io.kkcoca.transfer.database.tuning.source.SourceDatabaseTuningStrategy|advanced-database|All matching strategies are applied in Spring order; runtime strategy failures are downgraded by SourceDatabaseTuning.
aggregate|io.kkcoca.transfer.database.event.DatabaseEnvironmentChangedListener|advanced-database|All listeners are invoked synchronously in Spring order; a listener failure blocks the environment change.
internal|io.kkcoca.transfer.stage.sync.SyncReader|execution-stage|Default implementation only; no replacement or decoration contract in 0.x.
internal|io.kkcoca.transfer.stage.sync.SyncWriter|execution-stage|Default implementation only; no replacement or decoration contract in 0.x.
internal|io.kkcoca.transfer.stage.clean.ObjectCleaner|execution-stage|Default implementation only; no replacement or decoration contract in 0.x.
internal|io.kkcoca.transfer.stage.verify.Verifier|execution-stage|DefaultVerifier remains framework-owned; no replacement or decoration contract in 0.x.
internal|io.kkcoca.transfer.task.BatchExecutor|execution-stage|Framework-owned batch execution and recovery coordinator.
internal|io.kkcoca.transfer.control.service.ControlService|control-ledger|Framework-owned Task/Batch/Item ledger boundary.
<!-- kkcoca-extension-contract:end -->

## 四种契约语义

| 语义 | 含义 |
| --- | --- |
| `replace` | 宿主提供一个实现后，框架同职责默认实现退出；其他 Engine 能力继续装配。 |
| `replace-whole` | 宿主提供该入口后，整套默认 Engine 自动配置退出，宿主承担完整装配责任。 |
| `aggregate` | 框架收集全部实现并按约定组合，不存在“最后一个覆盖默认实现”。 |
| `internal` | 类型仅服务框架内部协作，0.x 不提供替换或装饰契约。 |

第一期没有 `decorate` 契约。需要统一鉴权、日志或指标时，优先在调用 `TransferEngine` 的应用服务边界完成；不要通过覆盖内部执行 Bean 建立隐式装饰链。

## 契约总表

| 扩展点 | 层级 | 语义 | 自动配置行为 | 宿主承担的责任 |
| --- | --- | --- | --- | --- |
| `TransferInstance` | 普通业务 | `aggregate` | 收集全部 Bean，按 `key()` 建立定义索引 | 定义主对象、关系、范围和业务策略；重复 key 导致启动失败 |
| `TransferEngine` | 公开门面 | `replace` | 默认 `TransferEngine` 退出，Task/Batch/Item 内部链继续装配 | 提供完整公开门面语义；不能假定另有默认门面可供装饰 |
| `TaskEngine` | Engine 内核 | `replace-whole` | `KKCocaTransferAutoConfiguration` 整体退出 | 自行装配控制账本、数据库运行时、执行器、调度器和公开门面 |
| `DatabaseConnectionManager` | 高级宿主 | `replace` | `ExternalDataSourceConnectionManager` 退出；外部数据源启动初始化器不再创建 | 连接激活、清理、可用性和环境切换正确性 |
| `TargetDatabaseInitializer` | 高级宿主 | `replace` | 默认目标库初始化器退出 | 目标结构初始化、版本检查、升级和失败语义 |
| `sourceJdbcTemplate` / `targetJdbcTemplate` | 数据库基础设施 | `replace-by-name` | 同名默认 Bean 退出 | Bean 类型正确并分别指向源库、目标库 |
| `sourceTransactionManager` / `targetTransactionManager` | 数据库基础设施 | `replace-by-name` | 同名默认 Bean 退出 | 事务管理器与对应数据源一致 |
| `SourceDatabaseTuningStrategy` | 高级宿主 | `aggregate` | 框架默认策略和宿主策略共同进入列表 | 准确声明支持的数据库；apply/restore 可重入；运行时异常会被调优层降级记录 |
| `DatabaseEnvironmentChangedListener` | 高级宿主 | `aggregate` | 与 Reader/Writer 等框架监听器一起同步执行 | 监听器必须快速、确定且可重放；异常会阻止环境切换完成 |
| `SyncReader` / `SyncWriter` | 执行阶段 | `internal` | 始终使用框架默认装配 | 第一阶段不向业务开放替换能力 |
| `ObjectCleaner` | 执行阶段 | `internal` | 由 `ItemCleanExecutor` 内部创建和管理 | 第一阶段不向业务开放替换能力 |
| `Verifier` | 执行阶段 | `internal` | `BatchExecutor` 使用 `DefaultVerifier` | 保持现状，不开放业务替换和装饰 |
| `BatchExecutor` / `ControlService` | 执行与账本 | `internal` | 由默认 Engine 统一装配 | 普通业务不得直接推进 Batch/Item 状态 |

## 普通业务推荐路径

普通 Spring Boot 应用只需要：

1. 提供名为 `sourceDataSource` 和 `targetDataSource` 的数据源；
2. 注册一个或多个 `TransferInstance` Bean；
3. 注入 `TransferEngine`，调用 `createTask()` 创建任务，或通过 `isDispatchRunning()`、`hasActiveBatches()` 查询调度状态。

普通业务不需要自定义 Reader、Writer、Cleaner、Verifier、TaskEngine 或控制账本组件。若必须接触这些类型，应该先确认需求是否已经超出“主对象驱动关联级联转储”的第一期编程模型。

## 高级宿主扩展边界

高级数据库扩展用于产品宿主、动态数据源平台或需要管理目标库结构生命周期的集成层，不属于每个转储业务都要实现的 SPI。

### DatabaseConnectionManager

宿主实现该接口后，框架不再创建外部数据源连接管理器。由于 `externalDataSourceRuntimeInitializer` 只在外部数据源连接管理器存在时创建，动态宿主还必须在正确时机驱动 `DatabaseRuntime` 的初始化或激活流程。

### TargetDatabaseInitializer

这是单点替换，不是多个初始化器的聚合。自定义实现必须保证：版本检查反映实际目标库状态；初始化和升级失败向上抛出；不能将未完成的目标结构误报为可用。

### SourceDatabaseTuningStrategy

这是组合点。Spring 注入顺序决定应用顺序，恢复时框架按相反顺序执行匹配策略。多个策略可以同时支持同一数据库。策略异常会降级记录而不阻断转储，因此不能在策略中承载业务正确性门禁。

### DatabaseEnvironmentChangedListener

这是同步组合点。监听器按 Spring 注入顺序执行；任何监听器异常都会停止后续通知并使环境切换失败。监听器适合失效连接相关缓存，不适合执行长耗时后台任务。

## 明确不支持的用法

- 注册自定义 `SyncReader` 或 `SyncWriter`，期待默认 Bean 自动退出；
- 注册 `ObjectCleaner` 或 `Verifier`，期待 Batch 执行链自动采用；
- 用 `@Primary`、同名 Bean 或 BeanPostProcessor 绕过上述边界；
- 提供一个空壳 `TaskEngine`，同时期待默认 Control、Database、Executor 和 `TransferEngine` 继续存在；
- 将高级数据库 SPI 作为每个 `TransferInstance` 的常规实现负担。

这些用法即使在某个 Spring 版本中偶然运行，也不属于 0.x 兼容性承诺。
