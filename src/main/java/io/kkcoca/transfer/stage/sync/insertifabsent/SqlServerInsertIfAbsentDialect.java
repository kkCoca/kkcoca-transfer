package io.kkcoca.transfer.stage.sync.insertifabsent;

/** SQL Server不存在时写入策略，HOLDLOCK用于封闭并发判断与插入窗口。 */
final class SqlServerInsertIfAbsentDialect extends AbstractBatchInsertIfAbsentDialect {

    @Override
    protected String buildInsertSql(InsertIfAbsentWriteContext context) {
        requireIdColumn(context);
        return "merge into " + context.getDefinition().getTableName()
                + " with (holdlock) as target using (values (" + parameters(context)
                + ")) as source (" + columns(context)
                + ") on target.ID=source.ID when not matched then insert ("
                + columns(context) + ") values (" + sourceColumns(context, "source") + ");";
    }
}
