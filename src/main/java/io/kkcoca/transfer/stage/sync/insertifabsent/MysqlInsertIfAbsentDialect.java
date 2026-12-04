package io.kkcoca.transfer.stage.sync.insertifabsent;

/**
 * MySQL 不存在时写入策略。
 * 重复键分支执行ID自赋值，数据值不变，但数据库UPDATE触发器仍可能被触发。
 */
final class MysqlInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        requireIdColumn(context);
        return context.getDefaultInsertSql() + " on duplicate key update ID=ID";
    }
}
