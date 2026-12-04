package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.database.DatabaseRuntime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** 协调单次任务调度前后的数据库调优生命周期。 */
public final class DatabaseDispatchLifecycle {

    /** 数据库调优生命周期日志。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseDispatchLifecycle.class);

    /** 串行执行数据库调优恢复的线程池。 */
    private final ExecutorService restoreExecutor;
    /** 当前调度是否已经提交 SYNC_DONE 恢复。 */
    private final AtomicBoolean syncDoneSubmitted = new AtomicBoolean(false);
    /** 当前调度是否已经提交 CLEAN_DONE 或安全关闭恢复。 */
    private final AtomicBoolean cleanDoneSubmitted = new AtomicBoolean(false);
    /** 是否已进入服务关闭阶段，关闭后拒绝新的常规恢复请求。 */
    private final AtomicBoolean closing = new AtomicBoolean(false);

    /** 数据库运行环境业务入口。 */
    private volatile DatabaseRuntime databaseRuntime;
    /** 最近一次异步恢复任务，下一轮调度前必须确认其结果。 */
    private volatile Future<Boolean> restoreFuture;

    /** 使用 daemon 单线程恢复器创建生产数据库调优生命周期。 */
    public DatabaseDispatchLifecycle() {
        this(Executors.newSingleThreadExecutor(daemonThreadFactory()));
    }

    /**
     * 使用指定线程池创建数据库调优生命周期，供测试或受控装配使用。
     *
     * @param restoreExecutor 数据库调优恢复线程池
     */
    public DatabaseDispatchLifecycle(ExecutorService restoreExecutor) {
        this.restoreExecutor = Objects.requireNonNull(restoreExecutor, "数据库调优恢复线程池不能为空");
    }

    /**
     * 设置数据库运行环境入口。
     *
     * @param databaseRuntime 数据库运行环境
     */
    public void setDatabaseRuntime(DatabaseRuntime databaseRuntime) {
        this.databaseRuntime = databaseRuntime;
    }

    /**
     * 等待上一轮恢复完成并应用本轮数据库调优。
     *
     * @return true 表示允许进入本轮任务调度
     */
    public boolean beforeDispatch() {
        if (closing.get()) {
            return false;
        }
        if (!awaitPreviousRestore()) {
            return false;
        }
        if (!invokeBeforeDispatch()) {
            return false;
        }
        syncDoneSubmitted.set(false);
        cleanDoneSubmitted.set(false);
        return true;
    }

    /** Sync 写入结束后异步恢复可提前恢复的数据库对象。 */
    public void onSyncDone() {
        if (closing.get()) {
            return;
        }
        restoreAsync(DatabaseDispatchEvent.SYNC_DONE, syncDoneSubmitted);
    }

    /** Clean 完成后异步恢复剩余数据库对象。 */
    public void onCleanDone() {
        if (closing.get()) {
            return;
        }
        restoreAsync(DatabaseDispatchEvent.CLEAN_DONE, cleanDoneSubmitted);
    }

    /** 原子关闭常规 Restore 提交入口，服务关闭后只允许 shutdown 事件。 */
    public void beginShutdown() {
        closing.set(true);
    }

    /**
     * Task 创建失败时，在连接回滚前同步完成调优补偿。
     *
     * @return true 表示调优补偿成功或无需补偿
     */
    public boolean restoreAfterTaskStartFailure() {
        if (Objects.isNull(databaseRuntime)) {
            return true;
        }
        syncDoneSubmitted.set(true);
        cleanDoneSubmitted.set(true);
        boolean restored = restore(DatabaseDispatchEvent.TASK_START_FAILED);
        if (restored) {
            LOGGER.info("Task创建失败后的数据库调优同步restore完成");
        } else {
            LOGGER.error("Task创建失败后的数据库调优同步restore失败");
        }
        return restored;
    }

    /** 空范围任务无写入和清理工作，返回成功前同步恢复全部临时调优。 */
    public boolean restoreAfterEmptyTask() {
        syncDoneSubmitted.set(true);
        cleanDoneSubmitted.set(true);
        boolean restored = restore(DatabaseDispatchEvent.CLEAN_DONE);
        LOGGER.info("空范围Task数据库调优恢复结束，success={}", restored);
        return restored;
    }

    /** 关闭时记录当前数据库恢复不安全，不执行目标库 DDL。 */
    public void onUnsafeShutdown() {
        if (isRestoreRunning()) {
            LOGGER.warn("已有数据库调优恢复仍在执行，跳过可能阻塞关闭线程的SHUTDOWN_UNSAFE通知");
            return;
        }
        restore(DatabaseDispatchEvent.SHUTDOWN_UNSAFE);
    }

    /** 活跃工作收敛后异步提交安全恢复。 */
    public void onSafeShutdown() {
        restoreAsync(DatabaseDispatchEvent.SHUTDOWN_SAFE, cleanDoneSubmitted);
    }

    /**
     * 判断当前调度是否已经提交任一恢复事件。
     *
     * @return true 表示存在已提交恢复
     */
    public boolean hasSubmittedRestore() {
        return syncDoneSubmitted.get() || cleanDoneSubmitted.get();
    }

    /**
     * 判断最近一次异步恢复是否仍在执行。
     *
     * @return true 表示恢复尚未完成
     */
    public boolean isRestoreRunning() {
        Future<Boolean> current = restoreFuture;
        return Objects.nonNull(current) && !current.isDone();
    }

    /**
     * 服务关闭时有界等待恢复任务，超时或中断时主动取消。
     *
     * @param timeoutMillis 最长等待毫秒数
     * @return true 表示恢复任务已经结束或不存在恢复任务
     */
    public boolean awaitRestoreOnShutdown(long timeoutMillis) {
        Future<Boolean> current = restoreFuture;
        if (Objects.isNull(current)) {
            return true;
        }
        try {
            current.get(timeoutMillis, TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException e) {
            current.cancel(true);
            Thread.currentThread().interrupt();
            LOGGER.warn("服务关闭等待数据库调优恢复时线程被中断，已取消恢复任务", e);
            return false;
        } catch (ExecutionException e) {
            LOGGER.warn("服务关闭等待数据库调优恢复时执行失败", e);
            return true;
        } catch (TimeoutException e) {
            current.cancel(true);
            LOGGER.error("服务关闭等待数据库调优恢复超时，等待毫秒数={}，已取消恢复任务",
                    timeoutMillis, e);
            return false;
        }
    }

    /** 终止恢复线程池，避免异常 DDL 阻塞 JVM 退出。 */
    public void shutdown() {
        restoreExecutor.shutdown();
        try {
            if (!restoreExecutor.awaitTermination(5L, TimeUnit.SECONDS)) {
                restoreExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            restoreExecutor.shutdownNow();
            Thread.currentThread().interrupt();
            LOGGER.warn("服务关闭等待数据库调优恢复线程池退出时被中断", e);
        }
    }

    /**
     * 调用数据库运行环境应用调度前调优，并将异常转换为失败结果。
     *
     * @return true 表示调优应用成功
     */
    private boolean invokeBeforeDispatch() {
        if (Objects.isNull(databaseRuntime)) {
            return true;
        }
        try {
            DatabaseTuningResult result = databaseRuntime.beforeDispatch();
            if (!result.isSuccess()) {
                LOGGER.error("数据库调优 prepare 失败: {}", result.getMessage());
            }
            return result.isSuccess();
        } catch (RuntimeException e) {
            LOGGER.error("数据库调优 prepare 异常", e);
            return false;
        }
    }

    /**
     * 等待上一轮异步恢复结束，并把恢复失败传播给下一轮调度。
     *
     * @return true 表示上一轮恢复成功或不存在上一轮恢复
     */
    private boolean awaitPreviousRestore() {
        Future<Boolean> previous = restoreFuture;
        if (Objects.isNull(previous)) {
            return true;
        }
        try {
            boolean restored = Boolean.TRUE.equals(previous.get());
            restoreFuture = null;
            if (!restored) {
                LOGGER.error("上一轮数据库调优恢复失败，禁止开始下一轮调度");
            }
            return restored;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("等待上一轮数据库调优恢复时线程被中断", e);
            return false;
        } catch (ExecutionException e) {
            restoreFuture = null;
            LOGGER.error("上一轮数据库调优恢复异常，禁止开始下一轮调度", e);
            return false;
        }
    }

    /**
     * 同步处理指定数据库调度事件。
     *
     * @param event 数据库调度阶段事实
     * @return true 表示对应调优恢复成功
     */
    private boolean restore(DatabaseDispatchEvent event) {
        if (Objects.isNull(databaseRuntime)) {
            return true;
        }
        try {
            DatabaseTuningResult result = databaseRuntime.handleDispatchEvent(event);
            if (!result.isSuccess()) {
                LOGGER.error("数据库调优 restore 失败, event={}, reason={}", event, result.getMessage());
            }
            return result.isSuccess();
        } catch (RuntimeException e) {
            LOGGER.error("数据库调优 restore 异常, event={}", event, e);
            return false;
        }
    }

    /**
     * 按事件幂等标记提交异步数据库调优恢复。
     *
     * @param event 数据库调度阶段事实
     * @param submitted 当前事件的幂等提交标记
     */
    private void restoreAsync(final DatabaseDispatchEvent event, AtomicBoolean submitted) {
        if (Objects.isNull(databaseRuntime) || !submitted.compareAndSet(false, true)) {
            return;
        }
        try {
            restoreFuture = restoreExecutor.submit(new Callable<Boolean>() {
                /** 执行数据库调优恢复并返回实际恢复结果。 */
                @Override
                public Boolean call() {
                    boolean restored = restore(event);
                    if (restored) {
                        LOGGER.info("数据库调优异步restore完成, event={}", event);
                    } else {
                        LOGGER.error("数据库调优异步restore失败, event={}", event);
                    }
                    return restored;
                }
            });
        } catch (RejectedExecutionException e) {
            LOGGER.error("数据库调优异步restore提交失败, event={}", event, e);
        }
    }

    /**
     * 创建不会阻止 JVM 退出的数据库调优恢复线程工厂。
     *
     * @return daemon 线程工厂
     */
    private static ThreadFactory daemonThreadFactory() {
        return new ThreadFactory() {
            /** {@inheritDoc} */
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "data-transfer-database-tuning-restore");
                thread.setDaemon(true);
                return thread;
            }
        };
    }
}
