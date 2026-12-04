# 数据库支持

KKCoca Transfer 的数据库能力包括自动识别、控制表脚本、运行期方言、Insert-if-absent、metadata 兼容、结构补齐和部分数据库专项调优。SQLite 只用于测试，不属于生产支持范围。

## 支持矩阵

| 数据库 | 自动识别 | 生产方言 | 控制表脚本 | 主要专项能力 |
| --- | --- | --- | --- | --- |
| MySQL | 是 | 是 | `MYSQL.sql` | Insert-if-absent、索引 DDL、时间精度兼容 |
| PostgreSQL | 是 | 是 | `POSTGRESQL.sql` | Insert-if-absent、源库参数调优 |
| Oracle | 是 | 是 | `ORACLE.sql` | LOB、索引 metadata、批量限制 |
| SQL Server | 是 | 是 | `SQLSERVER.sql` | Insert-if-absent、索引 DDL |
| DM | 是 | 是 | `DM.sql` | Schema/索引 metadata、Insert-if-absent |
| Kingbase | 是 | 是 | `KINGBASE.sql` | Schema 归一化、Insert-if-absent |
| Oscar | 是 | 是 | `OSCAR.sql` | Schema/索引 metadata、Insert-if-absent |
| GBase | 是 | 是 | `GBASE.sql` | LVARCHAR/CLOB、metadata 专项、保守 JDBC batch |
| Vastbase | 是 | 是 | 复用 `POSTGRESQL.sql` | PostgreSQL 兼容方言、显式产品识别 |
| SQLite | 是 | 否 | `SQLITE.sql` | 控制表和 Engine 内中性场景测试 |

## 自动识别

`DatabaseResolver` 优先读取显式 `DatabaseTypeAwareDataSource`，否则通过 JDBC metadata 的 URL 和产品名识别。

| 类型 | 常见 JDBC URL 前缀 |
| --- | --- |
| MySQL | `jdbc:mysql:` |
| Oracle | `jdbc:oracle:` |
| SQL Server | `jdbc:sqlserver:` |
| DM | `jdbc:dm:` |
| Kingbase | `jdbc:kingbase:`、`jdbc:kingbase8:` |
| PostgreSQL | `jdbc:postgresql:` |
| Oscar | `jdbc:oscar:`、`jdbc:shentong:` |
| GBase | `jdbc:gbase:`、`jdbc:gbasedbt...` |
| Vastbase | `jdbc:vastbase:`、`jdbc:highgo:`、`jdbc:hgdb:` |
| SQLite | `jdbc:sqlite:` |

Vastbase/HighGo/HGDB 驱动可能复用 PostgreSQL 协议，Resolver 会优先检查产品名；隔离数据源应实现 `DatabaseTypeAwareDataSource` 保留原始类型，避免被识别为 PostgreSQL。

不支持的 URL 会抛出 `UnsupportedDatabaseException`。错误信息会去除 URL 查询参数，避免把账号、密码或 token 带入日志。

## JDBC 驱动

Engine 不内嵌 JDBC 驱动。宿主负责：

- 选择与数据库版本匹配的驱动；
- 处理商业或私有驱动的许可与获取方式；
- 把驱动加入宿主运行时类路径；
- 在目标 JDK、连接池和数据库版本上完成兼容验证。

私有驱动不得提交到开源仓库、Engine JAR、sources JAR、测试证据或公开下载地址。

## 控制表

`ControlTableInitializer` 根据 `sourceDataSource` 自动选择控制表脚本，初始化：

```text
DT_TRANSFER_TASK
DT_TRANSFER_BATCH
DT_TRANSFER_ITEM
DT_TRANSFER_INDEX_CONTROL
```

初始化是显式动作：

```java
controlTableInitializer.initializeSourceControlTables();
```

控制表脚本只包含通用 `DT_TRANSFER_*` 结构，不包含产品业务表、产品版本表或历史升级链。

## JDBC batch 与 LOB

数据库类型提供推荐 IN 查询大小和 Writer batch 上限。当前关键差异：

- Oracle、DM、Oscar 推荐的单次 IN 值数量为 1000；
- SQLite 测试路径为 900；
- 其他生产库通常为 5000；
- GBase 普通 Writer batch 上限为 250，含 LOB 时为 100；
- GBase 支持宽 VARCHAR 投影和小 CLOB 的专项读取/写入策略；
- 其他库的默认 Writer batch 上限为 5000。

`datatransfer.engine.writer-jdbc-batch-size` 是宿主期望值，实际执行还会取数据库专项安全上限。不要假设配置 5000 就一定形成 5000 行的一次驱动调用。

## Insert-if-absent

Engine 为九类生产数据库提供 Insert-if-absent 策略，用于重试、共享对象和幂等写入。是否启用由 `TransferObjectDefinition.duplicateKeyAsSuccess` 决定。

启用该策略只表示“可识别的重复键写入按成功处理”，不表示所有约束异常都会被吞掉。非重复键错误、结构错误和连接错误仍应失败。

## 目标库生命周期

默认 `TargetDatabaseInitializer` 提供目标库版本检查、初始化和升级模板。默认实现不假定产品表结构；目标业务表由宿主准备，Engine 同时初始化通用控制表。

需要数据库生命周期时，宿主实现：

```java
TargetDatabaseInitializer
```

并明确区分：

- `checkVersion()`：只读检查；
- `initialize()`：迁移前准备；
- `upgrade()`：显式升级。

Engine 不根据表名猜测产品版本，也不会隐式运行产品升级脚本。

## 非破坏性 Schema 补齐

`TargetSchemaSupplementService` 的执行过程：

1. 调用方提供明确业务表名列表；
2. 分别读取源端和目标端 metadata；
3. 归一化为逻辑表、列和索引模型；
4. 比较差异；
5. 阻断不安全差异；
6. 只应用被判定为安全的 DDL；
7. 返回执行数量与跳过/不安全明细。

这不是“把源端结构无条件复制到目标端”。删除列、危险类型变化、无法可靠表达的国产库差异不会被静默应用。

## 调优与索引生命周期

当前内置能力包括：

- PostgreSQL 源端调优策略；
- 调度前统一应用源端/目标端调优；
- 按阶段恢复调优；
- 对 `indexLifecycleManaged=true` 的表管理普通非唯一索引；
- 使用 `DT_TRANSFER_INDEX_CONTROL` 保存 Prepare/Restore 结果。

索引生命周期会排除主键、唯一索引和无可靠 metadata 的特殊索引。DDL 标识符必须通过白名单校验，避免把任意外部字符串直接拼接为索引 SQL。

## 验证分层

| 层级 | 验证内容 | 发布定位/结论边界 |
| --- | --- | --- |
| 单元测试 | Resolver、Dialect、SQL、metadata 分支 | 只证明代码分支，不形成数据库版本支持结论 |
| SQLite HOST/SCN | 自动配置、控制表、根 ID 生产、关联执行和账本落库 | 只证明嵌入契约，不形成生产数据库支持结论 |
| Database Smoke | 目标版本真实连接、Reader/Writer/Verify/Cleaner/Restore | 是正式支持前最低要求 |
| DB-SCN | 真实数据库上的完整中性业务对象生命周期 | 形成指定数据库版本的兼容性证据 |
| PERF | 更高数据量、并发、故障恢复和性能基线 | 性能声明要求 |

“代码存在方言”和“某数据库所有版本已认证”是两件事。公开支持清单应附带数据库版本、JDBC 驱动版本、JDK、验证级别和日期。

## 当前公开支持结论

当前仓库中的方言、控制表和 SQLite 中性场景证明框架具备对应数据库适配代码和独立嵌入能力，但不等于所有数据库版本已经完成公开认证。

正式支持清单将按 `Certified`、`Compatible` 和 `Experimental` 分级，并为每一项记录数据库版本、JDBC 驱动版本、JDK、验证层级、验证日期和已知限制。在公开的真实数据库证据形成前，不对未列明版本作兼容性保证。

### 2026-08-31 非 Oscar 验证快照

宿主应用在 JDK `1.8.0_151` 下完成了 12 条十万主对象 L2 场景，覆盖 MySQL、PostgreSQL、Oracle、Vastbase、SQL Server、DM 和 Kingbase 的同构与异构链路：

| 场景 | 结果 | 验证边界 |
| --- | --- | --- |
| MySQL → MySQL | 通过 | 十万主对象完整生命周期 |
| PostgreSQL → PostgreSQL | 通过 | 十万主对象完整生命周期 |
| Oracle → Oracle | 通过 | 十万主对象完整生命周期 |
| Vastbase → Vastbase | 通过 | 十万主对象完整生命周期 |
| SQL Server → SQL Server | 通过 | 十万主对象完整生命周期 |
| DM → DM | 通过 | 十万主对象完整生命周期 |
| Kingbase → Kingbase | 通过 | 十万主对象完整生命周期 |
| PostgreSQL → Vastbase | 通过 | 十万主对象完整生命周期 |
| Vastbase → Oracle | 通过 | 十万主对象完整生命周期 |
| DM → Kingbase | 通过 | 十万主对象完整生命周期 |
| Kingbase → MySQL | 通过 | 十万主对象完整生命周期 |
| SQL Server → DM | 通过 | 十万主对象完整生命周期，并完成独立 Smoke 复核 |

这组结果证明上述指定测试环境中的完整 Task/Batch/Item 状态闭环成立，但旧证据没有完整固化数据库服务端版本，因此当前仅作为 `Compatible` 候选证据，不能标记为 `Certified`。后续真实库场景会自动记录数据库产品版本、JDBC 驱动版本和 JDK，形成可公开复核的版本级支持清单。

Oscar 的同构及相关异构场景因数据库服务器不可用而记为“外部环境阻断”，不是代码通过或代码失败。GBase 当前具备适配代码和专项测试，但本轮没有形成不依赖 Oscar 的完整 L2 认证证据。Oscar 与 GBase 均不因本轮结果获得版本级兼容性保证。
