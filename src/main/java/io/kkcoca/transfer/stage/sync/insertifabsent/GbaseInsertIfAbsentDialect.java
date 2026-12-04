package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.database.dialect.DatabaseType;

/** GBase 8s不存在时写入策略。 */
final class GbaseInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    public int resolveBatchSize(int configuredBatchSize) {
        return Math.min(super.resolveBatchSize(configuredBatchSize),
                DatabaseType.GBASE.getMaxWriterJdbcBatchSize(true));
    }

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        return mergeUsingSelect(context, "from systables where tabid=1");
    }
}
