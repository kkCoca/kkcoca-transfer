package io.kkcoca.transfer.stage.sync.transaction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 数据转储同步事务执行器，负责在单个 batch 内同时管理源库和目标库事务。
 *
 * @author by AI.Coding
 * @date 2026-05-26
 */
public class SyncTransactionExecutor {

    /** 同步事务分段耗时日志。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(SyncTransactionExecutor.class);
    /** 源库事务管理器。 */
    private final PlatformTransactionManager sourceTransactionManager;
    /** 目标库事务管理器。 */
    private final PlatformTransactionManager targetTransactionManager;

    /**
     * 创建数据转储同步事务执行器。
     *
     * @param sourceTransactionManager 源库事务管理器
     * @param targetTransactionManager 目标库事务管理器
     */
    public SyncTransactionExecutor(PlatformTransactionManager sourceTransactionManager,
            PlatformTransactionManager targetTransactionManager) {
        this.sourceTransactionManager = sourceTransactionManager;
        this.targetTransactionManager = targetTransactionManager;
    }

    /**
     * 在同步事务内执行有返回值回调。
     *
     * @param callback 事务回调
     * @param <T> 返回值类型
     * @return 回调执行结果
     */
    public <T> T execute(Supplier<T> callback) {
        validate(callback);
        boolean profileEnabled = LOGGER.isDebugEnabled();
        long totalStartNanos = profileEnabled ? System.nanoTime() : 0L;
        TransactionStatus sourceStatus = sourceTransactionManager.getTransaction(new DefaultTransactionDefinition());
        TransactionStatus targetStatus = targetTransactionManager.getTransaction(new DefaultTransactionDefinition());
        try {
            long callbackStartNanos = profileEnabled ? System.nanoTime() : 0L;
            T result = callback.get();
            long callbackMillis = elapsedMillis(callbackStartNanos, profileEnabled);
            // 两个数据源都在提交前完成业务校验，保证运行期失败能整体回滚。
            long targetCommitStartNanos = profileEnabled ? System.nanoTime() : 0L;
            targetTransactionManager.commit(targetStatus);
            long targetCommitMillis = elapsedMillis(targetCommitStartNanos, profileEnabled);
            long sourceCommitStartNanos = profileEnabled ? System.nanoTime() : 0L;
            sourceTransactionManager.commit(sourceStatus);
            if (profileEnabled) {
                long sourceCommitMillis = elapsedMillis(sourceCommitStartNanos, true);
                LOGGER.debug("同步事务分段耗时，callbackMillis={},targetCommitMillis={},"
                                + "sourceCommitMillis={},totalMillis={}",
                        callbackMillis, targetCommitMillis, sourceCommitMillis,
                        elapsedMillis(totalStartNanos, true));
            }
            return result;
        } catch (RuntimeException e) {
            rollback(sourceStatus, targetStatus);
            throw e;
        }
    }

    /**
     * 在同步事务内执行无返回值回调。
     *
     * @param callback 事务回调
     */
    public void execute(final Runnable callback) {
        validate(callback);
        execute(new Supplier<Void>() {
            /**
             * 执行无返回值事务回调。
             *
             * @return 空结果
             */
            @Override
            public Void get() {
                callback.run();
                return null;
            }
        });
    }

    /**
     * 校验事务回调和事务管理器。
     *
     * @param callback 事务回调
     */
    private void validate(Object callback) {
        if (Objects.isNull(sourceTransactionManager)) {
            throw new IllegalStateException("源库事务管理器不能为空");
        }
        if (Objects.isNull(targetTransactionManager)) {
            throw new IllegalStateException("目标库事务管理器不能为空");
        }
        if (Objects.isNull(callback)) {
            throw new IllegalStateException("同步事务回调不能为空");
        }
    }

    /**
     * 回滚源库和目标库事务。
     *
     * @param sourceStatus 源库事务状态
     * @param targetStatus 目标库事务状态
     */
    private void rollback(TransactionStatus sourceStatus, TransactionStatus targetStatus) {
        rollbackQuietly(targetTransactionManager, targetStatus);
        rollbackQuietly(sourceTransactionManager, sourceStatus);
    }

    /**
     * 安静回滚单个事务。
     *
     * @param transactionManager 事务管理器
     * @param status 事务状态
     */
    private void rollbackQuietly(PlatformTransactionManager transactionManager, TransactionStatus status) {
        try {
            if (Objects.nonNull(transactionManager) && Objects.nonNull(status) && !status.isCompleted()) {
                transactionManager.rollback(status);
            }
        } catch (RuntimeException ignored) {
            // 保留原始同步失败原因，回滚异常由事务管理器日志暴露。
        }
    }

    /** 将纳秒起点转换为当前经过的毫秒数。 */
    private long elapsedMillis(long startNanos, boolean enabled) {
        return enabled ? (System.nanoTime() - startNanos) / 1000000L : 0L;
    }
}
