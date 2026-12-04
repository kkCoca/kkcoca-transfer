package io.kkcoca.transfer.stage.sync.insertifabsent;

/** 达梦不存在时写入策略。 */
final class DmInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        return mergeUsingSelect(context, "from dual");
    }
}
