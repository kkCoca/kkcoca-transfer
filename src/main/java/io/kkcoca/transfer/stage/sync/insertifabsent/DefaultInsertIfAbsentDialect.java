package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.sql.Statement;
import java.util.Objects;

/**
 * 默认不存在时写入策略，逐条写入并将重复键视为业务成功。
 */
final class DefaultInsertIfAbsentDialect implements InsertIfAbsentDialect {

    @Override
    public int resolveBatchSize(int configuredBatchSize) {
        return 1;
    }

    @Override
    public SyncWriteResult write(InsertIfAbsentWriteContext context) {
        int writeCount = 0;
        try {
            for (SqlParameterSource parameter : context.getBatchParameters()) {
                try {
                    int[] updateCounts = context.executeBatch(context.getDefaultInsertSql(),
                            new SqlParameterSource[] { parameter });
                    writeCount += sumUpdateCounts(updateCounts, 1);
                } catch (DuplicateKeyException e) {
                    writeCount++;
                }
            }
            return SyncWriteResult.success(writeCount);
        } catch (RuntimeException e) {
            return SyncWriteResult.failure(writeCount,
                    context.getDefinition().getObjectType() + "写入失败："
                            + e.getClass().getSimpleName());
        }
    }

    private int sumUpdateCounts(int[] updateCounts, int attemptedCount) {
        if (Objects.isNull(updateCounts) || updateCounts.length == 0) {
            return 0;
        }
        if (updateCounts.length == 1 && updateCounts[0] == Statement.SUCCESS_NO_INFO) {
            return attemptedCount;
        }
        int writeCount = 0;
        for (int updateCount : updateCounts) {
            if (updateCount == Statement.SUCCESS_NO_INFO) {
                writeCount++;
            } else if (updateCount == Statement.EXECUTE_FAILED) {
                throw new IllegalStateException("批量写入存在失败项");
            } else {
                writeCount += updateCount;
            }
        }
        return writeCount;
    }
}
