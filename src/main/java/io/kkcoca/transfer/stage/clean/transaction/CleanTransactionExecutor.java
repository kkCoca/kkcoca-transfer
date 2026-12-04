package io.kkcoca.transfer.stage.clean.transaction;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 数据转储清理事务执行器，负责管理源库 item 分段清理事务。
 *
 * @author by AI.Coding
 * @date 2026-05-27
 */
public class CleanTransactionExecutor {

    /** 源库事务管理器。 */
    private final PlatformTransactionManager transactionManager;

    /**
     * 创建清理事务执行器。
     *
     * @param transactionManager 源库事务管理器
     */
    public CleanTransactionExecutor(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    /**
     * 在独立源库清理事务内执行回调。
     *
     * @param callback 事务回调
     * @param <T> 返回值类型
     * @return 回调结果
     */
    public <T> T execute(Supplier<T> callback) {
        validate(callback);
        TransactionStatus status = transactionManager.getTransaction(new DefaultTransactionDefinition());
        try {
            T result = callback.get();
            transactionManager.commit(status);
            return result;
        } catch (RuntimeException e) {
            rollbackQuietly(status);
            throw e;
        }
    }

    /**
     * 校验事务回调和事务管理器。
     *
     * @param callback 事务回调
     */
    private void validate(Object callback) {
        if (Objects.isNull(transactionManager)) {
            throw new IllegalStateException("源库事务管理器不能为空");
        }
        if (Objects.isNull(callback)) {
            throw new IllegalStateException("清理事务回调不能为空");
        }
    }

    /**
     * 安静回滚源库清理事务。
     *
     * @param status 事务状态
     */
    private void rollbackQuietly(TransactionStatus status) {
        try {
            if (Objects.nonNull(status) && !status.isCompleted()) {
                transactionManager.rollback(status);
            }
        } catch (RuntimeException ignored) {
            // 保留原始清理失败原因，回滚异常由事务管理器日志暴露。
        }
    }
}
