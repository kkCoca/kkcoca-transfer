package io.kkcoca.transfer.stage.sync.insertifabsent;

/** SQLite 不存在时写入策略，使用 ON CONFLICT(ID) DO NOTHING 消除重复主键异常。 */
final class SqliteInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        requireIdColumn(context);
        return context.getDefaultInsertSql() + " on conflict (ID) do nothing";
    }
}
