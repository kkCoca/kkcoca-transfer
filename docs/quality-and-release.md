# 质量与发布

KKCoca Transfer 的公开质量结论只针对本仓库中的独立 Engine。宿主应用的业务定义、真实业务一致性和生产数据库现场不由 Engine 单元测试替代，也不应混入框架的公开构建基线。

## 本地质量门禁

要求 JDK 8 和 Maven 3.6+。

```bash
mvn clean verify
```

该命令完成以下检查：

- 编译 Java 8 源码并执行单元、组件和 SQLite 中性场景测试；
- 验证 `TransferInstance`、范围发现、普通/多级/共享/递归关系执行和 Task 状态闭环；
- 验证 Cleaner 默认关闭、关系节点 `skipClean()` 和 Verify 阶段失败恢复；
- 验证 Spring Boot 自动配置的生效与退让契约；
- 将当前 JAR/POM 安装到隔离 Maven 仓库，并由独立 Spring Boot Consumer 只按发布坐标完成编译、自动配置、提交和进度查询；
- 验证控制表、数据库方言、Schema 安全差异和数据库运行期分支；
- 生成主 JAR、sources JAR、javadoc JAR 和 JaCoCo 报告；
- 审计主 JAR 的自动配置元数据、Liquibase SPI、控制表脚本、包边界和嵌套依赖。

测试套件和用例数量会随能力演进变化，不在文档中冻结。发布判断以当次 `mvn clean verify` 生成的 Surefire、Invoker 和 JaCoCo 报告为准；任何 Failure、Error 或非预期 Skipped 都必须阻断发布。

## 测试分层

| 层级 | 目的 | 当前公开仓库责任 |
| --- | --- | --- |
| Unit | 验证状态机、方言、关系定义和执行器等单一职责 | `mvn clean verify` 默认执行 |
| HOST | 验证 Engine 作为单一依赖嵌入 Spring Boot 的装配契约 | Engine 测试工程中的中性宿主场景 |
| SCN | 验证任务创建、范围发现、关系执行、Verify/Cleaner 和状态收敛 | Engine 测试工程中的 SQLite 完整场景 |
| DB | 验证指定数据库版本、JDBC 驱动和真实 DDL/DML 行为 | 数据库支持声明前必须单独执行 |
| PERF | 验证明确数据规模和并发条件下的吞吐、资源和恢复基线 | 性能声明前必须单独执行 |

Unit、HOST 和 SCN 证明框架代码及嵌入契约成立，但不能自动推出某个生产数据库版本已经认证。数据库支持级别与证据要求见[数据库支持](database-support.md)。

## 中性订单场景证据

Engine 测试工程中的历史订单示例演示第一期公开编程模型的完整声明能力：

- [历史订单转储定义](../src/test/java/io/kkcoca/transfer/scenario/order/HistoryOrderTransferDefinition.java)：覆盖普通子对象、多级对象、共享对象、`skipClean()` 保留和递归关系，并提供显式开启清理的 `CleanHistoryOrderTransferDefinition` 子类；
- [跨进程断点恢复场景测试](../src/test/java/io/kkcoca/transfer/scenario/recovery/ProcessRestartRecoveryScenarioTest.java)：以两个独立 JVM 证明控制账本的 `SYNC_DONE` 断点能跨进程被重新发现，并从持久化阶段继续。

范围发现与分批、Cleaner 边界（`NOT_CLEANED`/`SKIPPED` 物化与 `skipClean()` 生效）、Verify 失败重试和超时回收等行为证据，由 `task`、`stage`、`producer`、`control` 包下的单元与组件测试分别覆盖。

测试可以读取控制账本核对框架事实，但普通用户代码不应注入控制 DAO、BatchQueue、TaskEngine、Verifier 或 Cleaner。恢复场景中的断点准备与恢复断言只用于制造确定性失败，不构成第一期公开 SPI。

## 自动门禁

| 门禁 | 阻断条件 |
| --- | --- |
| Maven Enforcer | POM 出现重复依赖版本治理问题 |
| 架构边界 | Engine 生产类不在 `io.kkcoca.transfer`，或 JAR 出现 `com/**` 业务包 |
| 自动配置契约 | 缺少双数据源仍装配、已有用户 Bean 不退让，或抢占标准 `transactionManager` |
| 外部消费契约 | 独立 Consumer 不能只通过 `io.github.kkcoca:kkcoca-transfer` 坐标解析 JAR/POM、完成自动配置和最小 Task |
| 公开内容 | 出现产品标识、内部模块/工作项、私网地址、开发机绝对路径、私钥或非占位凭据 |
| 文档链接 | README 或 docs 中的本地文件链接指向不存在的公开文件 |
| 关系场景 | 普通、多级、共享、递归关系不能由框架统一执行或不能正确收敛状态 |
| 恢复场景 | Verify 瞬时失败不能从 `SYNC_DONE` 继续、重复执行 Sync，或 Task 不能最终收敛 |
| JAR 审计 | 缺少自动配置、Liquibase SPI、9 份控制表脚本，或包含业务初始化脚本、嵌套 JAR |
| Source/Javadoc | sources 或 javadoc 附件生成失败 |
| 发布 Tag | Tag、POM 非 SNAPSHOT 版本和 CHANGELOG 版本章节不一致 |

主 JAR 必须包含：

```text
META-INF/spring.factories
META-INF/services/liquibase.database.Database
META-INF/LICENSE
sql/control/*.sql
io/kkcoca/transfer/**
```

主 JAR 必须不包含：

```text
com/**
sql/init/**
sql/upgrade/**
**/*.jar
```

JDBC 驱动由宿主应用按目标数据库和许可证自行提供，不应嵌入 Engine 制品。

## 发布物

`mvn clean verify` 应生成：

```text
target/kkcoca-transfer-<version>.jar
target/kkcoca-transfer-<version>-sources.jar
target/kkcoca-transfer-<version>-javadoc.jar
target/site/jacoco/index.html
```

发布候选版本还应检查：

- `dependency:tree` 不包含私有仓库才能取得的依赖；
- 主 JAR 不包含 JDBC 驱动、宿主业务类、真实连接配置或业务表初始化脚本；
- sources 和 javadoc 不包含敏感注释、内部路径或宿主应用源码；
- README、配置项、扩展点和代码示例与当前公开 API 一致；
- 所声明支持的数据库版本具有对应 DB 级验证证据；
- 所声明的性能指标具有可复现的 PERF 环境和测试条件。

## 文档与敏感信息

公开仓库必须满足：

- 示例只使用中性业务语义和 `${ENVIRONMENT_VARIABLE}` 一类占位符；
- 不包含客户名、内网地址、数据库凭据、Token、私有驱动地址或内部仓库地址；
- 不公开内部应用源码、原始生产日志、数据库现场连接信息和未脱敏证据；
- 不引用未随公开快照发布的内部阶段文档；
- 架构和能力描述以当前公开代码为事实源；
- Java 示例与 Java 8、Spring Boot 2.7 API 保持一致。

公开仓库根目录可独立执行：

```powershell
./scripts/Test-PublicContent.ps1 -Root .
```

扫描器覆盖源码、测试、文档、配置和工作流。唯一实现白名单是扫描器自身，因为它必须包含被禁止的检测签名；业务源码、测试数据、文档和配置没有路径级豁免。

内部真实数据库回归可以作为维护者的补充发布证据，但公开结论只能披露经过脱敏、可解释且与具体版本绑定的结果，不能把内部环境结果写成对所有用户环境的普遍保证。

## 正式发布前的治理要求

当前 `1.0.2` 可以独立构建和嵌入验证，版权主体（The KKCoca Transfer Authors）、NOTICE、POM 的 `developers`、`url`、`scm` 信息已经就位，但尚不代表已经完成正式开源发布。CI 已覆盖公开快照独立构建、文档断链、三类 JAR 产物以及发布 Tag/POM/CHANGELOG 一致性。首次公开发布前至少还需要完成：

- 完成第三方依赖许可证的正式审计并留存记录；
- 在公开仓库启用私有安全漏洞接收渠道，并确认维护渠道与版本支持策略；
- 建立正式版本号、API 稳定级别、兼容策略和升级说明；
- 配置制品签名和公开 Maven 仓库（Maven Central）发布流程；
- 为公开声明支持的数据库版本保留可复核的 DB 级验证记录。

## 发布 Definition of Done

一个 KKCoca Transfer 版本只有同时满足以下条件，才可声明达到公开发布质量：

1. `mvn clean verify` 在干净检出中通过；
2. Unit、HOST 和 SCN 测试通过，失败、错误和跳过项得到解释；
3. 主 JAR、sources JAR 和 javadoc JAR 生成并通过内容审计；
4. 公开快照只包含白名单文件，且能够脱离内部仓库独立构建；
5. 公开文档无断链、无内部模块引用、无敏感信息，并与当前 API 一致；
6. 数据库兼容性和性能声明具有与版本绑定的验证证据；
7. 许可证、版权、社区治理、版本策略和发布渠道已经完成；
8. 已知限制和不兼容变更在发布说明中如实披露。

未满足治理项时，可以将版本描述为开发快照或预发布版本，但不能声明已经完成正式开源发布。
