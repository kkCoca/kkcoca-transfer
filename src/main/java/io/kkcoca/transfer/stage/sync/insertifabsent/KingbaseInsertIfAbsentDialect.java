package io.kkcoca.transfer.stage.sync.insertifabsent;

/** KingbaseES 不存在时写入策略。 */
final class KingbaseInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        requireIdColumn(context);
        return context.getDefaultInsertSql() + " on conflict (ID) do nothing";
    }
}
