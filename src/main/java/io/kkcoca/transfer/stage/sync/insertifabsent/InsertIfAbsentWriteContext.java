package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 数据不存在时写入所需的不可变上下文。
 */
public final class InsertIfAbsentWriteContext {

    private final TransferObjectDefinition<?> definition;
    private final String defaultInsertSql;
    private final List<String> columns;
    private final SqlParameterSource[] batchParameters;
    private final int jdbcBatchSize;
    private final BatchExecutor batchExecutor;

    public InsertIfAbsentWriteContext(TransferObjectDefinition<?> definition, String defaultInsertSql,
            List<String> columns, SqlParameterSource[] batchParameters,
            int jdbcBatchSize, BatchExecutor batchExecutor) {
        this.definition = Objects.requireNonNull(definition, "同步定义不能为空");
        this.defaultInsertSql = Objects.requireNonNull(defaultInsertSql, "默认插入SQL不能为空");
        this.columns = Collections.unmodifiableList(new ArrayList<String>(columns));
        this.batchParameters = batchParameters.clone();
        this.jdbcBatchSize = jdbcBatchSize;
        this.batchExecutor = Objects.requireNonNull(batchExecutor, "批量执行器不能为空");
    }

    TransferObjectDefinition<?> getDefinition() {
        return definition;
    }

    String getDefaultInsertSql() {
        return defaultInsertSql;
    }

    List<String> getColumns() {
        return columns;
    }

    SqlParameterSource[] getBatchParameters() {
        return batchParameters.clone();
    }

    int getJdbcBatchSize() {
        return jdbcBatchSize;
    }

    int[] executeBatch(String sql, SqlParameterSource[] parameters) {
        return batchExecutor.execute(sql, parameters);
    }

    /** 执行一次 JDBC Batch，由 DefaultSyncWriter 统一补充性能计时。 */
    public interface BatchExecutor {
        int[] execute(String sql, SqlParameterSource[] parameters);
    }
}
