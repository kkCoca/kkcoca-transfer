package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.stage.clean.transaction.CleanTransactionExecutor;
import io.kkcoca.transfer.task.CleanModeResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Timestamp;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Item 清理执行器，负责按固定条件值数量拆分事务并维护可恢复清理检查点。
 *
 * @author by AI.Coding
 * @date 2026-07-12
 */
public class ItemCleanExecutor {

    /** 日志记录器。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(ItemCleanExecutor.class);

    /** 默认单个清理事务处理的条件值数量。 */
    private static final int DEFAULT_TRANSACTION_SIZE = 5000;
    /** 分段事务失败后的默认安全重试次数；覆盖 SQL Server 同批次并发清理的短暂异常窗口。 */
    private static final int DEFAULT_CHUNK_RETRY_COUNT = 5;
    /** 有 owner 的并发清理首次重试退避毫秒数。 */
    private static final long CHUNK_RETRY_BASE_DELAY_MILLIS = 100L;

    /** 控制账本服务。 */
    private final ControlService controlService;
    /** 单对象业务清理器。 */
    private final ObjectCleaner objectCleaner;
    /** 源库清理事务执行器。 */
    private final CleanTransactionExecutor transactionExecutor;
    /** 单个事务处理的条件值数量。 */
    private final int transactionSize;
    /** Item 异步清理线程池。 */
    private final ThreadPoolExecutor cleanExecutor;
    /** Item 异步入口的固定全局容量。 */
    private final Semaphore submitCapacity;
    /** Item 异步截止时间监视器。 */
    private final ScheduledExecutorService timeoutWatchdog;
    /** 按全局唯一 itemId 保存本机物理执行记录。 */
    private final ConcurrentMap<Long, ItemCleanAttempt> inFlightItems =
            new ConcurrentHashMap<Long, ItemCleanAttempt>();
    /** 物理表当前占用的执行槽。 */
    private final ConcurrentMap<String, AtomicInteger> inFlightTableCounts =
            new ConcurrentHashMap<String, AtomicInteger>();
    /** 对象级收尾并发配置解析器。 */
    private final CleanModeResolver cleanModeResolver;
    /** 单次异步执行超时毫秒数。 */
    private final long executionTimeoutMillis;
    /** 是否进入 Sync 完成后的 Clean 收尾阶段。 */
    private volatile boolean tailPhase;

    /**
     * 创建 Item 清理执行器。
     *
     * @param controlService 控制账本服务
     * @param objectCleaner 单对象业务清理器
     * @param transactionExecutor 源库清理事务执行器
     * @param transactionSize 单个事务处理的条件值数量
     */
    public ItemCleanExecutor(ControlService controlService, ObjectCleaner objectCleaner,
            CleanTransactionExecutor transactionExecutor, int transactionSize) {
        this(controlService, objectCleaner, transactionExecutor, transactionSize, 1, null, 60);
    }

    /**
     * 创建同时支持同步与异步入口的 Item 清理执行器。
     *
     * @param cleanThreads 固定异步并发数
     * @param cleanModeResolver 表级收尾并发解析器
     * @param timeoutMinutes 单次异步执行超时分钟数
     */
    public ItemCleanExecutor(ControlService controlService, ObjectCleaner objectCleaner,
            CleanTransactionExecutor transactionExecutor, int transactionSize, int cleanThreads,
            CleanModeResolver cleanModeResolver, int timeoutMinutes) {
        this.controlService = controlService;
        this.objectCleaner = objectCleaner;
        this.transactionExecutor = transactionExecutor;
        this.transactionSize = transactionSize > 0 ? transactionSize : DEFAULT_TRANSACTION_SIZE;
        int concurrency = cleanThreads > 0 ? cleanThreads : 1;
        this.cleanExecutor = (ThreadPoolExecutor) Executors.newFixedThreadPool(concurrency, new CleanThreadFactory());
        this.submitCapacity = new Semaphore(concurrency);
        this.timeoutWatchdog = Executors.newSingleThreadScheduledExecutor(new CleanTimeoutThreadFactory());
        this.cleanModeResolver = cleanModeResolver;
        this.executionTimeoutMillis = (timeoutMinutes > 0 ? timeoutMinutes : 60) * 60L * 1000L;
    }

    /** 进入 Sync 阶段，新提交 Item 的同表并发统一限制为一。 */
    public void enterSyncPhase() { tailPhase = false; }

    /** 进入 Clean 收尾阶段，新提交 Item 使用对象定义的表级并发度。 */
    public void enterTailPhase() { tailPhase = true; }

    /**
     * 原子完成 itemId 去重、容量与同表并发检查以及线程池提交。
     *
     * @param command 已由调用方查询并领取 owner 的 Item 命令
     * @return 提交状态和对应执行记录
     */
    public synchronized CleanSubmitResult trySubmit(final ItemCleanCommand command) {
        if (command == null || command.getItem() == null || command.getItem().getId() == null) {
            return CleanSubmitResult.of(CleanSubmitStatus.REJECTED, null);
        }
        final Long itemId = command.getItem().getId();
        ItemCleanAttempt duplicate = inFlightItems.get(itemId);
        if (duplicate != null) {
            duplicate.addCompletion(command.getCompletion());
            return CleanSubmitResult.of(CleanSubmitStatus.DUPLICATE, duplicate);
        }
        String tableName = normalizeTableName(command.getItem().getTableName());
        if (!hasTableCapacity(command.getItem(), tableName) || !submitCapacity.tryAcquire()) {
            return CleanSubmitResult.of(CleanSubmitStatus.FULL, null);
        }
        final ItemCleanAttempt attempt = new ItemCleanAttempt(command.getItem().getBatchId(),
                command.getWorkerId(), command.getClaimTime(),
                System.currentTimeMillis() + executionTimeoutMillis);
        attempt.addCompletion(command.getCompletion());
        inFlightItems.put(itemId, attempt);
        incrementTableCount(tableName);
        final Future<?> future;
        try {
            future = cleanExecutor.submit(new Runnable() {
                /** 在物理线程内执行共享分段清理核心，并且只在 finally 释放执行记录。 */
                @Override
                public void run() { runAsync(command, itemId, tableName, attempt); }
            });
        } catch (RejectedExecutionException e) {
            inFlightItems.remove(itemId, attempt);
            decrementTableCount(tableName);
            submitCapacity.release();
            return CleanSubmitResult.of(CleanSubmitStatus.REJECTED, attempt);
        }
        attempt.bindFuture(future);
        try {
            scheduleTimeout(command, itemId, attempt);
        } catch (RejectedExecutionException e) {
            // Watchdog 已关闭时仍由同一超时处理路径取消任务；不得提前释放已提交 Callable 的物理槽。
            handleAsyncTimeout(command, itemId, attempt);
        }
        return CleanSubmitResult.of(CleanSubmitStatus.ACCEPTED, attempt);
    }

    /** 执行异步 Item，并在 Callable 真正退出后释放物理活跃状态和条件执行记录。 */
    private void runAsync(ItemCleanCommand command, Long itemId, String tableName,
            ItemCleanAttempt attempt) {
        // watchdog 可能已取消排队 Future；未抢到启动权时直接返回，资源已由 watchdog 释放。
        if (!attempt.tryStart()) {
            return;
        }
        ObjectCleanResult result;
        attempt.markPhysicalActive();
        try {
            result = clean(command.getItem(), command.getWorkerId(), command.getClaimTime(),
                    command.getOwnerStatus(), false);
        } catch (RuntimeException e) {
            result = ObjectCleanResult.failed("对象清理执行异常：" + describeFailure(e));
        } finally {
            cleanupAttempt(itemId, tableName, attempt);
        }
        // 先释放物理资源再通知调度器，完成回调可立即为同表下一个 Item 重新申请槽位。
        attempt.complete(result);
    }

    /** 为当前 itemId 和执行尝试登记一次条件化超时取消。 */
    private void scheduleTimeout(final ItemCleanCommand command, final Long itemId,
            final ItemCleanAttempt attempt) {
        long delayMillis = Math.max(0L, attempt.getDeadline() - System.currentTimeMillis());
        ScheduledFuture<?> timeoutFuture = timeoutWatchdog.schedule(new Runnable() {
            /** 仅当前 attempt 仍占用 itemId 时取消 Future 并按原 owner 记录失败。 */
            @Override
            public void run() { handleAsyncTimeout(command, itemId, attempt); }
        }, delayMillis, TimeUnit.MILLISECONDS);
        attempt.bindTimeoutWatchdog(timeoutFuture);
    }

    /** 取消超时 Future；已启动任务等待 finally，未启动任务由 watchdog 直接回收。 */
    private void handleAsyncTimeout(ItemCleanCommand command, Long itemId,
            ItemCleanAttempt attempt) {
        if (inFlightItems.get(itemId) != attempt) {
            return;
        }
        Future<?> future = attempt.getFuture();
        if (future == null || (!future.cancel(true) && future.isDone())) {
            return;
        }
        boolean cleanupBeforeStart = future.isCancelled() && attempt.claimCleanupBeforeStart();
        // 超时回写复用原 owner CAS；旧 attempt 无权覆盖新 owner 或同 itemId 的新执行。
        ObjectCleanResult timeoutResult = markFailed(command.getItem(),
                valueOrZero(command.getItem().getCleanCount()), "Item异步清理执行超时",
                command.getWorkerId(), command.getClaimTime(), command.getOwnerStatus());
        // 排队 Future 被取消后不会执行 finally，先落 owner CAS，再恢复表计数、容量和 item 去重记录。
        if (cleanupBeforeStart) {
            cleanupAttempt(itemId, command.getItem().getTableName(), attempt);
        }
        attempt.complete(timeoutResult);
        LOGGER.warn("Item异步清理执行超时，已取消Future并按启动状态处理资源，itemId={},batchId={},started={}",
                itemId, command.getItem().getBatchId(), !cleanupBeforeStart);
    }

    /** 判断执行器是否仍保存排队中或物理执行中的 Item。 */
    public boolean hasActiveWork() { return !inFlightItems.isEmpty(); }

    /** 幂等释放 Item 的表计数、全局容量和条件去重记录。 */
    private void cleanupAttempt(Long itemId, String tableName, ItemCleanAttempt attempt) {
        if (attempt.cleanup()) {
            attempt.cancelTimeoutWatchdog();
            attempt.markPhysicalInactive();
            decrementTableCount(normalizeTableName(tableName));
            submitCapacity.release();
            inFlightItems.remove(itemId, attempt);
        }
    }

    /** 等待当前 Item 全部物理退出，超时后保留记录供调用方继续判断。 */
    public void awaitIdle() {
        long deadline = System.currentTimeMillis() + 60000L;
        while (hasActiveWork() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(10L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 按领取 owner 判断是否仍有对应批次的本机 Item 物理执行记录。 */
    public boolean hasActiveItems(Long batchId, String workerId, Timestamp claimTime) {
        for (ItemCleanAttempt attempt : inFlightItems.values()) {
            if (Objects.equals(batchId, attempt.getBatchId())
                    && Objects.equals(workerId, attempt.getWorkerId())
                    && Objects.equals(claimTime, attempt.getClaimTime())) {
                return true;
            }
        }
        return false;
    }

    /** 停止接收新任务和截止时间回调，并等待已提交 Callable 自然退出。 */
    public void shutdown() {
        timeoutWatchdog.shutdownNow();
        cleanExecutor.shutdown();
    }

    /** 仅供渐进迁移期测试按原线程池并发数配置执行器，不接管外部线程池实例。 */
    public synchronized void configureConcurrency(int concurrency) {
        int target = Math.max(1, concurrency);
        int current = cleanExecutor.getMaximumPoolSize();
        if (target == current) {
            return;
        }
        if (target > current) {
            cleanExecutor.setMaximumPoolSize(target);
            cleanExecutor.setCorePoolSize(target);
            submitCapacity.release(target - current);
            return;
        }
        // 兼容入口只在测试初始化阶段调用；缩容时同步收回空闲许可。
        submitCapacity.tryAcquire(current - target);
        cleanExecutor.setCorePoolSize(target);
        cleanExecutor.setMaximumPoolSize(target);
    }

    /** 判断当前阶段指定物理表是否仍有执行槽。 */
    private boolean hasTableCapacity(ItemControl item, String tableName) {
        AtomicInteger count = inFlightTableCounts.get(tableName);
        int active = count == null ? 0 : count.get();
        int concurrency = tailPhase && cleanModeResolver != null
                ? cleanModeResolver.resolveCleanConcurrency(item.getObjectType()) : 1;
        return active < Math.max(1, concurrency);
    }

    /** 增加物理表执行计数。 */
    private void incrementTableCount(String tableName) {
        AtomicInteger created = new AtomicInteger();
        AtomicInteger count = inFlightTableCounts.putIfAbsent(tableName, created);
        (count == null ? created : count).incrementAndGet();
    }

    /** 减少物理表执行计数并清理空计数器。 */
    private void decrementTableCount(String tableName) {
        AtomicInteger count = inFlightTableCounts.get(tableName);
        if (count != null && count.decrementAndGet() == 0) {
            inFlightTableCounts.remove(tableName, count);
        }
    }

    /** 统一空表名，确保同一未声明物理表仍受串行保护。 */
    private String normalizeTableName(String tableName) { return tableName == null ? "" : tableName; }

    /**
     * 从已提交检查点继续清理单个 item。
     *
     * @param item 对象明细控制记录
     * @return item 最终清理结果
     */
    public ObjectCleanResult clean(ItemControl item) {
        return clean(item, null, null, null, false);
    }

    /**
     * 从已提交检查点继续清理单个 item，并在每个分段提交时刷新 Clean owner 心跳。
     *
     * @param item 对象明细控制记录
     * @param workerId Clean 批次 owner，Inline Clean 可为空
     * @param claimTime Clean 批次领取时间，Inline Clean 可为空
     * @return item 最终清理结果
     */
    public ObjectCleanResult clean(ItemControl item, String workerId, Timestamp claimTime) {
        return clean(item, workerId, claimTime, BatchStatus.CLEANING, false);
    }

    /**
     * 从已提交检查点继续清理单个 item，并将每个事务绑定到指定批次状态和 owner。
     *
     * @param item 对象明细控制记录
     * @param workerId 批次 owner
     * @param claimTime 批次领取时间
     * @param ownerStatus owner 必须保持的批次状态
     * @return item 最终清理结果
     */
    public ObjectCleanResult clean(ItemControl item, String workerId, Timestamp claimTime,
            BatchStatus ownerStatus) {
        return clean(item, workerId, claimTime, ownerStatus, true);
    }

    /**
     * 按调用场景执行分段清理，并控制 owner fencing 位于删除前或提交前。
     *
     * @param item 对象明细控制记录
     * @param workerId 批次 owner
     * @param claimTime 批次领取时间
     * @param ownerStatus owner 必须保持的批次状态
     * @param fenceBeforeDelete 是否在业务删除前锁定 owner
     * @return item 最终清理结果
     */
    private ObjectCleanResult clean(ItemControl item, String workerId, Timestamp claimTime,
            BatchStatus ownerStatus, boolean fenceBeforeDelete) {
        String validationError = validate(item);
        if (Objects.nonNull(validationError)) {
            if (Objects.nonNull(item) && Objects.nonNull(controlService)) {
                return markFailed(item, valueOrZero(item.getCleanCount()), validationError,
                        workerId, claimTime, ownerStatus);
            }
            return ObjectCleanResult.failed(validationError);
        }
        while (true) {
            int expectedOffset = valueOrZero(item.getCleanOffset());
            int committedCleanCount = valueOrZero(item.getCleanCount());
            long chunkStartedNanos = System.nanoTime();
            ChunkCommitResult commitResult = cleanChunk(item, expectedOffset,
                    committedCleanCount, workerId, claimTime, ownerStatus, fenceBeforeDelete);
            if (commitResult.getResult().hasFailure()) {
                return commitResult.getResult();
            }
            logCleanProgress(item, expectedOffset, committedCleanCount, chunkStartedNanos);
            ItemCleanStatus cleanStatus = ItemCleanStatus.valueOf(item.getCleanStatus());
            if (ItemCleanStatus.SKIPPED.equals(cleanStatus)) {
                return ObjectCleanResult.skipped();
            }
            if (ItemCleanStatus.CLEANED.equals(cleanStatus)) {
                return ObjectCleanResult.cleaned(valueOrZero(item.getCleanCount()));
            }
        }
    }

    /**
     * 在一个源库事务内删除分段并推进检查点。
     *
     * @param item 对象明细控制记录
     * @param expectedOffset 更新前进度
     * @param committedCleanCount 已提交实际删除数量
     * @return 分段提交结果
     */
    private ChunkCommitResult cleanChunk(final ItemControl item,
            final int expectedOffset, final int committedCleanCount,
            final String workerId, final Timestamp claimTime,
            final BatchStatus ownerStatus, final boolean fenceBeforeDelete) {
        final String expectedStatus = item.getCleanStatus();
        final String expectedFailReason = item.getFailReason();
        final ObjectCleanRequest request = ObjectCleanRequest.fromItem(item, transactionSize);
        int retryCount = 0;
        while (true) {
            try {
                return transactionExecutor.execute(new Supplier<ChunkCommitResult>() {
                /** {@inheritDoc} */
                @Override
                public ChunkCommitResult get() {
        // Inline Clean 必须在 DELETE 前锁住 CLEANING owner，Scheduled Clean 仍在提交前刷新心跳。
                    if (fenceBeforeDelete) {
                        assertOwner(item, workerId, claimTime, ownerStatus);
                    }
                    ObjectCleanResult cleanResult = objectCleaner.clean(request);
                    if (cleanResult.hasFailure()) {
                        throw new ChunkCleanFailureException(cleanResult);
                    }
                    ItemCleanStatus progressStatus = ItemCleanStatus.valueOf(item.getCleanStatus());
                    if (ItemCleanStatus.NOT_CLEANED.equals(progressStatus)
                            && valueOrZero(item.getCleanOffset()) <= expectedOffset) {
                        throw new IllegalStateException("ObjectCleaner未推进Item清理进度");
                    }
                    boolean updated = controlService.updateItemCleanProgress(item.getId(), expectedOffset,
                            valueOrZero(item.getCleanOffset()), valueOrZero(item.getCleanCount()),
                            progressStatus, null);
                    if (!updated) {
                        throw new CleanProgressUpdateException(item.getId(), expectedOffset);
                    }
                    if (!fenceBeforeDelete) {
                        // Scheduled Clean 保持提交前 fencing，避免提前锁 Batch 行串行化同批次的跨表删除。
                        assertOwner(item, workerId, claimTime, ownerStatus);
                    }
                    return new ChunkCommitResult(cleanResult, valueOrZero(item.getCleanCount()));
                }
                });
            } catch (ChunkCleanFailureException e) {
                restoreItemProgress(item, expectedOffset, committedCleanCount,
                        expectedStatus, expectedFailReason);
                // 当前事务已由 CleanTransactionExecutor 回滚；先就地重试，避免一次性驱动/锁异常
                // 消耗整个 Batch 的重试额度。业务删除与检查点始终在同一事务内，不会重复提交。
                if (e.getCleanResult().isRetryable()
                        && retryCount < DEFAULT_CHUNK_RETRY_COUNT) {
                    retryCount++;
                    if (!pauseBeforeRetry(item, retryCount, workerId, claimTime, ownerStatus)) {
                        return new ChunkCommitResult(markFailed(item, committedCleanCount,
                                "清理分段重试被中断", workerId, claimTime, ownerStatus), committedCleanCount);
                    }
                    continue;
                }
                return new ChunkCommitResult(markFailed(item, committedCleanCount,
                        e.getCleanResult().getFailReason(), workerId, claimTime, ownerStatus), committedCleanCount);
            } catch (CleanOwnershipLostException e) {
                restoreItemProgress(item, expectedOffset, committedCleanCount,
                        expectedStatus, expectedFailReason);
                // owner 已变化时禁止旧 worker 回写 Item 失败，保留最后一个已提交检查点供新 owner 恢复。
                return new ChunkCommitResult(ObjectCleanResult.failed(e.getMessage()), committedCleanCount);
            } catch (RuntimeException e) {
                restoreItemProgress(item, expectedOffset, committedCleanCount,
                        expectedStatus, expectedFailReason);
                return new ChunkCommitResult(markFailed(item, committedCleanCount,
                        "清理分段执行异常：" + describeFailure(e),
                        workerId, claimTime, ownerStatus), committedCleanCount);
            }
        }
    }

    /**
     * 对并发清理失败做有限指数退避，避免死锁牺牲事务立即重入同一锁竞争窗口。
     */
    private boolean pauseBeforeRetry(ItemControl item, int retryNumber,
            String workerId, Timestamp claimTime, BatchStatus ownerStatus) {
        if (!hasOwnerContext(workerId, claimTime, ownerStatus)) {
            return true;
        }
        long exponentialDelay = CHUNK_RETRY_BASE_DELAY_MILLIS << Math.min(retryNumber - 1, 4);
        long itemId = Objects.isNull(item.getId()) ? 0L : item.getId().longValue();
        long jitter = Math.floorMod(itemId, 97L);
        try {
            Thread.sleep(exponentialDelay + jitter);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * 在分段事务外记录 item 失败，保留最后一次成功提交的进度和累计删除数。
     *
     * @param item 对象明细控制记录
     * @param cleanCount 已提交实际删除数量
     * @param failReason 失败原因
     * @return 失败结果
     */
    private ObjectCleanResult markFailed(ItemControl item, int cleanCount, String failReason,
            String workerId, Timestamp claimTime, BatchStatus ownerStatus) {
        if (hasOwnerContext(workerId, claimTime, ownerStatus)) {
            // Scheduler Clean 的失败回写必须与 Batch owner 原子绑定，旧 worker 不得覆盖新 owner 的检查点。
            boolean updated = controlService.updateItemCleanResultByOwner(item.getId(), item.getBatchId(),
                    workerId, claimTime, ownerStatus, cleanCount, ItemCleanStatus.FAILED, failReason);
            if (!updated) {
                return ObjectCleanResult.failed("Clean批次owner已失效：batchId=" + item.getBatchId()
                        + ", workerId=" + workerId);
            }
        } else {
            // 无 owner 的直接调用只用于显式低层执行，沿用 Item 条件外失败回写。
            controlService.updateItemCleanResult(item.getId(), cleanCount, ItemCleanStatus.FAILED, failReason);
        }
        item.setCleanCount(cleanCount);
        item.setCleanStatus(ItemCleanStatus.FAILED.name());
        item.setFailReason(failReason);
        return ObjectCleanResult.failed(failReason);
    }

    /** 记录Cleaner已确定的通用分段进度。 */
    private void logCleanProgress(ItemControl item, int expectedOffset,
            int committedCleanCount, long chunkStartedNanos) {
        long elapsedMillis = (System.nanoTime() - chunkStartedNanos) / 1_000_000L;
        LOGGER.info("{} Clean分段完成，itemId={}，batchId={}，table={}，offset={}->{}, conditionCount={}，currentCleanCount={}，cumulativeCleanCount={}，status={}，elapsedMs={}",
                item.getObjectType(), item.getId(), item.getBatchId(), item.getTableName(),
                expectedOffset, valueOrZero(item.getCleanOffset()),
                valueOrZero(item.getCleanOffset()) - expectedOffset,
                valueOrZero(item.getCleanCount()) - committedCleanCount,
                valueOrZero(item.getCleanCount()), item.getCleanStatus(), elapsedMillis);
    }

    /** 事务失败时恢复Cleaner在内存Item上推进的状态。 */
    private void restoreItemProgress(ItemControl item, int cleanOffset, int cleanCount,
            String cleanStatus, String failReason) {
        item.setCleanOffset(cleanOffset);
        item.setCleanCount(cleanCount);
        item.setCleanStatus(cleanStatus);
        item.setFailReason(failReason);
    }

    /** 判断是否提供了完整的批次 owner fencing 上下文。 */
    private boolean hasOwnerContext(String workerId, Timestamp claimTime, BatchStatus ownerStatus) {
        return Objects.nonNull(workerId) && Objects.nonNull(claimTime) && Objects.nonNull(ownerStatus);
    }

    /**
     * 在业务删除前校验并锁定当前批次 owner；事务提交前其他 worker 无法替换该 owner。
     */
    private void assertOwner(ItemControl item, String workerId, Timestamp claimTime, BatchStatus ownerStatus) {
        if (hasOwnerContext(workerId, claimTime, ownerStatus)
                && !controlService.touchBatchHeartbeatByOwner(
                item.getBatchId(), workerId, claimTime, ownerStatus)) {
            throw new CleanOwnershipLostException(item.getBatchId(), workerId);
        }
    }

    /**
     * 校验执行依赖和 item。
     *
     * @param item 对象明细控制记录
     * @return 空表示校验通过
     */
    private String validate(ItemControl item) {
        if (Objects.isNull(item)) {
            return "清理item不能为空";
        }
        if (Objects.isNull(controlService) || Objects.isNull(objectCleaner)
                || Objects.isNull(transactionExecutor)) {
            return "清理分段事务组件未完整配置";
        }
        if (valueOrZero(item.getCleanOffset()) < 0) {
            return "清理进度不能为负数";
        }
        return null;
    }

    /** 提取最深层异常类型和消息，避免兼容性错误只剩 ControlException。 */
    private String describeFailure(RuntimeException error) {
        Throwable current = error;
        Throwable deepest = error;
        while (Objects.nonNull(current)) {
            deepest = current;
            current = current.getCause();
        }
        String message = deepest.getMessage();
        if (Objects.isNull(message) || message.trim().isEmpty()) {
            return deepest.getClass().getSimpleName();
        }
        String normalized = message.replace('\r', ' ').replace('\n', ' ');
        return deepest.getClass().getSimpleName() + "，原因="
                + (normalized.length() > 200 ? normalized.substring(0, 200) : normalized);
    }
    /**
     * 将可空计数转换为零起始值。
     *
     * @param value 可空计数
     * @return 非空计数
     */
    private int valueOrZero(Integer value) {
        return Objects.isNull(value) ? 0 : value.intValue();
    }

    /** 为独立 Clean 资源创建可识别的守护线程。 */
    private static class CleanThreadFactory implements ThreadFactory {
        /** 线程序号。 */
        private final AtomicInteger sequence = new AtomicInteger();

        /** 创建 Clean 工作线程。 */
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "data-transfer-clean-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }

    /** 为 Item 超时监视器创建可识别的守护线程。 */
    private static class CleanTimeoutThreadFactory implements ThreadFactory {
        /** 创建单一 Clean 超时监视线程。 */
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "data-transfer-clean-timeout");
            thread.setDaemon(true);
            return thread;
        }
    }

    /**
     * 分段提交结果。
     *
     * @author by AI.Coding
     * @date 2026-07-12
     */
    private static class ChunkCommitResult {
        /** 清理结果。 */
        private final ObjectCleanResult result;
        /** 累计实际删除数量。 */
        private final int cleanCount;

        /** 创建分段提交结果。 */
        private ChunkCommitResult(ObjectCleanResult result, int cleanCount) {
            this.result = result;
            this.cleanCount = cleanCount;
        }

        /** 获取清理结果。 */
        private ObjectCleanResult getResult() { return result; }
        /** 获取累计实际删除数量。 */
        private int getCleanCount() { return cleanCount; }
    }

    /**
     * 分段业务删除失败异常，用于触发当前事务回滚。
     *
     * @author by AI.Coding
     * @date 2026-07-12
     */
    private static class ChunkCleanFailureException extends RuntimeException {
        /** 清理失败结果。 */
        private final ObjectCleanResult cleanResult;

        /** 创建分段业务删除失败异常。 */
        private ChunkCleanFailureException(ObjectCleanResult cleanResult) {
            super(cleanResult.getFailReason());
            this.cleanResult = cleanResult;
        }

        /** 获取清理失败结果。 */
        private ObjectCleanResult getCleanResult() { return cleanResult; }
    }

    /**
     * Clean owner 丢失异常，用于回滚旧 worker 当前分段且禁止覆盖 Item 状态。
     *
     * @author by AI.Coding
     * @date 2026-07-15
     */
    private static class CleanOwnershipLostException extends RuntimeException {
        /** 创建 Clean owner 丢失异常。 */
        private CleanOwnershipLostException(Long batchId, String workerId) {
            super("Clean批次owner已失效：batchId=" + batchId + ", workerId=" + workerId);
        }
    }

    /**
     * 清理进度条件更新失败异常，用于回滚已经执行的业务删除。
     *
     * @author by AI.Coding
     * @date 2026-07-12
     */
    private static class CleanProgressUpdateException extends RuntimeException {
        /** 创建清理进度条件更新失败异常。 */
        private CleanProgressUpdateException(Long itemId, int expectedOffset) {
            super("清理进度更新失败：itemId=" + itemId + ", expectedOffset=" + expectedOffset);
        }
    }
}
