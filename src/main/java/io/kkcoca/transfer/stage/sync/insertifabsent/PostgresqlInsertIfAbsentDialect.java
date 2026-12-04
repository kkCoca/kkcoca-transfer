package io.kkcoca.transfer.stage.sync.insertifabsent;

/**
 * PostgreSQL 不存在时写入策略，使用 ON CONFLICT 避免唯一键异常破坏当前事务。
 */
final class PostgresqlInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        requireIdColumn(context);
        return context.getDefaultInsertSql() + " on conflict (ID) do nothing";
    }
}
