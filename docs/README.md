# KKCoca Transfer 文档

本目录只保留与当前公开版本一致的产品文档。研发阶段方案、迁移基线和工作包验收记录不属于开源用户文档，不在此归档。

## 快速使用

- [快速开始](getting-started.md)：以最小 Spring Boot 工程定义业务对象、关系和转储范围。
- [配置参考](configuration.md)：Engine 参数、数据源约定和调优原则。

## 项目定位与架构

- [项目定位与同类项目差异](positioning.md)：解释项目解决的问题、适用边界和选型差异。
- [项目定位章程](project-charter.md)：记录项目长期目标与架构决策依据。
- [架构与恢复模型](architecture.md)：说明主对象分区、Task/Batch/Item 账本、级联执行和失败恢复。

## API、扩展与数据库

- [第一期开源编程模型](extension-points.md)：普通业务代码可以依赖的公开 API 与能力边界。
- [Spring Boot 自动配置扩展契约](auto-configuration-contract.md)：高级宿主可以替换或聚合的 Bean 契约。
- [数据库支持](database-support.md)：数据库矩阵、控制表、方言、目标库生命周期和调优能力。

## 质量与发布

- [质量与发布](quality-and-release.md)：测试分层、本地门禁、发布物和正式发布标准。

## 推荐阅读顺序

第一次接入建议依次阅读：

1. [项目定位与同类项目差异](positioning.md)
2. [快速开始](getting-started.md)
3. [第一期开源编程模型](extension-points.md)
4. [架构与恢复模型](architecture.md)
5. [配置参考](configuration.md)

只有需要替换数据库生命周期、连接管理或完整 Engine 链时，才需要阅读自动配置扩展契约。

## 维护规则

- 文档只描述当前实现、公开契约或已经冻结的项目定位。
- 阶段计划、临时类名、迁移清单和一次性验收记录不进入本目录。
- 公共 API 和自动配置契约发生变化时，必须同时更新机器可读清单、对应文档和契约测试。
- 数据库能力只能按已有实现和验证证据表述，不把计划中的适配声明为已支持。
