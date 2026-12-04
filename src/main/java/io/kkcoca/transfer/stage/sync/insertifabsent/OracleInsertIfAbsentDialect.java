package io.kkcoca.transfer.stage.sync.insertifabsent;

/** Oracle 不存在时写入策略。 */
final class OracleInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        return mergeUsingSelect(context, "from dual");
    }
}
