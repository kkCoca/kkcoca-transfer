package io.kkcoca.transfer.stage.clean;

import java.sql.Timestamp;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Item 一次物理执行记录，区分 Future 取消与 Callable 真正退出。
 *
 * @author by AI.Coding
 */
final class ItemCleanAttempt {
    private final Long batchId;
    private final String workerId;
    private final Timestamp claimTime;
    private volatile Future<?> future;
    private volatile ScheduledFuture<?> timeoutWatchdog;
    private final long deadline;
    private final AtomicBoolean physicalActive = new AtomicBoolean(false);
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean cleaned = new AtomicBoolean(false);
    private final AtomicBoolean completed = new AtomicBoolean(false);
    private final CopyOnWriteArrayList<Consumer<ObjectCleanResult>> completions =
            new CopyOnWriteArrayList<Consumer<ObjectCleanResult>>();

    /** 创建绑定批次 owner 和超时边界的执行记录。 */
    ItemCleanAttempt(Long batchId, String workerId, Timestamp claimTime, long deadline) {
        this.batchId = batchId;
        this.workerId = workerId;
        this.claimTime = claimTime;
        this.deadline = deadline;
    }
    /** 绑定线程池提交返回的 Future。 */
    void bindFuture(Future<?> future) { this.future = future; }
    /** 绑定当前执行尝试的超时监视任务。 */
    void bindTimeoutWatchdog(ScheduledFuture<?> timeoutWatchdog) {
        this.timeoutWatchdog = timeoutWatchdog;
    }
    /** Callable 退出时取消尚未触发的超时监视任务。 */
    void cancelTimeoutWatchdog() {
        ScheduledFuture<?> watchdog = timeoutWatchdog;
        if (watchdog != null) {
            watchdog.cancel(false);
        }
    }
    /** 只有真正进入 Callable 的线程才能取得执行权。 */
    boolean tryStart() { return started.compareAndSet(false, true); }
    /** 由 watchdog 取得尚未启动 attempt 的清理权。 */
    boolean claimCleanupBeforeStart() { return started.compareAndSet(false, true); }
    /** 统一的幂等 cleanup 门闩，避免 watchdog 与 Callable finally 重复释放。 */
    boolean cleanup() { return cleaned.compareAndSet(false, true); }
    /** 标记 Callable 已物理进入。 */
    void markPhysicalActive() { physicalActive.set(true); }
    /** 标记 Callable 已在 finally 中物理退出。 */
    void markPhysicalInactive() { physicalActive.set(false); }
    /** 登记等待本次物理执行结果的回调，重复提交与首次提交共享同一执行结果。 */
    void addCompletion(Consumer<ObjectCleanResult> completion) {
        if (completion != null) {
            completions.add(completion);
        }
    }
    /** 超时或正常完成时仅通知一次等待方，单个回调异常不得影响资源释放。 */
    void complete(ObjectCleanResult result) {
        if (!completed.compareAndSet(false, true)) {
            return;
        }
        for (Consumer<ObjectCleanResult> completion : completions) {
            try {
                completion.accept(result);
            } catch (RuntimeException ignored) {
                // 调用方回调失败由调用方自己的聚合重试闭环，不阻塞执行器释放物理记录。
            }
        }
    }
    /** 获取批次 ID。 */
    public Long getBatchId() { return batchId; }
    /** 获取 owner workerId。 */
    public String getWorkerId() { return workerId; }
    /** 获取 owner 领取时间。 */
    public Timestamp getClaimTime() { return claimTime; }
    /** 获取线程池 Future。 */
    public Future<?> getFuture() { return future; }
    /** 获取执行超时边界。 */
    public long getDeadline() { return deadline; }
    /** 判断 Callable 是否仍物理活跃。 */
    public boolean isPhysicalActive() { return physicalActive.get(); }
}
