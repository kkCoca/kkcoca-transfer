package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.stage.sync.SyncWriteResult;

/**
 * 数据不存在时写入的数据库执行策略。
 */
public interface InsertIfAbsentDialect {

    /**
     * 获取实际 JDBC 批次大小。
     *
     * @param configuredBatchSize Writer 配置的 JDBC 批次大小
     * @return 当前策略实际使用的批次大小
     */
    int resolveBatchSize(int configuredBatchSize);

    /**
     * 写入数据，已存在的数据按业务成功处理。
     *
     * @param context 本次写入上下文
     * @return 写入结果
     */
    SyncWriteResult write(InsertIfAbsentWriteContext context);
}
