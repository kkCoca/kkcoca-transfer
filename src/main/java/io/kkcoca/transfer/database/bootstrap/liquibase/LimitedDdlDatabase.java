package io.kkcoca.transfer.database.bootstrap.liquibase;

import liquibase.statement.SqlStatement;

/**
 * 国产数据库受控 DDL 生成能力。
 *
 * <p>该接口只声明 Liquibase Database 能否生成指定 Statement，不代表具体业务场景
 * 获准执行该 DDL。结构补齐仍由 {@code LiquibaseSchemaDifferenceApplier} 的新增类白名单
 * 限制，索引生命周期可以在独立控制账本保护下使用 {@code DROP INDEX}。</p>
 */
public interface LimitedDdlDatabase {

    /** 判断当前适配能力是否允许生成指定 Liquibase Statement。 */
    boolean supportsDdlStatement(SqlStatement statement);

    /** 将 JDBC 逻辑类型映射为目标数据库物理类型描述。 */
    String renderColumnType(int jdbcType, Integer length, Integer precision, Integer scale);
}
