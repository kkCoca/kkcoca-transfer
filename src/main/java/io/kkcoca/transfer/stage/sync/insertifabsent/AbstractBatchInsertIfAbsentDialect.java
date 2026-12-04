package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** 使用数据库原生SQL批量完成不存在时写入的公共执行骨架。 */
abstract class AbstractBatchInsertIfAbsentDialect implements InsertIfAbsentDialect {

    private static final String ID_COLUMN = "ID";

    @Override
    public int resolveBatchSize(int configuredBatchSize) {
        return Math.max(1, configuredBatchSize);
    }

    @Override
    public final SyncWriteResult write(InsertIfAbsentWriteContext context) {
        int writeCount = 0;
        try {
            String sql = buildInsertSql(context);
            SqlParameterSource[] parameters = context.getBatchParameters();
            int batchSize = resolveBatchSize(context.getJdbcBatchSize());
            for (int start = 0; start < parameters.length; start += batchSize) {
                SqlParameterSource[] batch = copyRange(parameters, start,
                        Math.min(start + batchSize, parameters.length));
                ensureBatchSucceeded(context.executeBatch(sql, batch));
                writeCount += batch.length;
            }
            return SyncWriteResult.success(writeCount);
        } catch (RuntimeException e) {
            return SyncWriteResult.failure(writeCount,
                    context.getDefinition().getObjectType() + "写入失败："
                            + e.getClass().getSimpleName());
        }
    }

    /** 构建当前数据库不存在时写入SQL。 */
    protected abstract String buildInsertSql(InsertIfAbsentWriteContext context);

    /** 校验同步数据包含统一主键ID。 */
    protected final void requireIdColumn(InsertIfAbsentWriteContext context) {
        for (String column : context.getColumns()) {
            if (ID_COLUMN.equalsIgnoreCase(column)) {
                return;
            }
        }
        throw new IllegalArgumentException("不存在时写入缺少ID列："
                + context.getDefinition().getTableName());
    }

    /** 获取逗号分隔的目标列。 */
    protected final String columns(InsertIfAbsentWriteContext context) {
        return String.join(",", context.getColumns());
    }

    /** 获取逗号分隔的命名参数。 */
    protected final String parameters(InsertIfAbsentWriteContext context) {
        List<String> parameters = new ArrayList<String>();
        for (String column : context.getColumns()) {
            parameters.add(":" + column);
        }
        return String.join(",", parameters);
    }

    /** 获取带来源别名的逗号分隔列。 */
    protected final String sourceColumns(InsertIfAbsentWriteContext context, String sourceAlias) {
        List<String> columns = new ArrayList<String>();
        for (String column : context.getColumns()) {
            columns.add(sourceAlias + "." + column);
        }
        return String.join(",", columns);
    }

    /** 获取命名参数到来源列的SELECT投影。 */
    protected final String sourceProjection(InsertIfAbsentWriteContext context) {
        List<String> projections = new ArrayList<String>();
        for (String column : context.getColumns()) {
            projections.add(":" + column + " as " + column);
        }
        return String.join(",", projections);
    }

    /** 构建使用单行SELECT作为来源的insert-only MERGE。 */
    protected final String mergeUsingSelect(InsertIfAbsentWriteContext context, String fromClause) {
        requireIdColumn(context);
        return "merge into " + context.getDefinition().getTableName()
                + " target using (select " + sourceProjection(context) + " " + fromClause
                + ") source on (target.ID=source.ID) when not matched then insert ("
                + columns(context) + ") values (" + sourceColumns(context, "source") + ")";
    }

    private SqlParameterSource[] copyRange(SqlParameterSource[] parameters, int start, int end) {
        SqlParameterSource[] result = new SqlParameterSource[end - start];
        System.arraycopy(parameters, start, result, 0, result.length);
        return result;
    }

    private void ensureBatchSucceeded(int[] updateCounts) {
        if (updateCounts == null) {
            return;
        }
        for (int updateCount : updateCounts) {
            if (updateCount == Statement.EXECUTE_FAILED) {
                throw new IllegalStateException("批量写入存在失败项");
            }
        }
    }
}
