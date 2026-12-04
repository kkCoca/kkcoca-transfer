package io.kkcoca.transfer.stage.sync.insertifabsent;

/** Vastbase 不存在时写入策略。 */
final class VastbaseInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        requireIdColumn(context);
        return context.getDefaultInsertSql() + " on conflict (ID) do nothing";
    }
}
