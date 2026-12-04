package io.kkcoca.transfer.stage.sync.insertifabsent;

/** Oscar不存在时写入策略。 */
final class OscarInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        return mergeUsingSelect(context, "from dual");
    }
}
