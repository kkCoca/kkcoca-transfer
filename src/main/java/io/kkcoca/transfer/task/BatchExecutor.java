package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemSyncStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import io.kkcoca.transfer.stage.clean.ObjectCleanResult;
import io.kkcoca.transfer.stage.sync.SyncReadRequest;
import io.kkcoca.transfer.stage.sync.SyncReadResult;
import io.kkcoca.transfer.stage.sync.SyncReader;
import io.kkcoca.transfer.stage.sync.SyncRequest;
import io.kkcoca.transfer.stage.sync.SyncResult;
import io.kkcoca.transfer.stage.sync.SyncWriteRequest;
import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import io.kkcoca.transfer.stage.sync.SyncWriter;
import io.kkcoca.transfer.stage.sync.transaction.SyncTransactionExecutor;
import io.kkcoca.transfer.stage.verify.Verifier;
import io.kkcoca.transfer.stage.verify.VerifyResult;
import io.kkcoca.transfer.util.ObjectIdOrdering;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Batch 轮次执行器，封装并行提交、超时 fencing、物理活跃跟踪和单批次状态机。
 *
 * @author by AI.Coding
 * @date 2026-07-09
 */
public class BatchExecutor {

    /** 日志记录器。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(BatchExecutor.class);
    private static final String ROOT_FILTER_COLUMN = "ID";
    /** 批次执行提交失败的稳定原因前缀。 */
    private static final String SUBMIT_FAILURE_PREFIX = "批次执行提交失败：";

    /** 控制账本服务。 */
    private final ControlService controlService;
    /** 默认 Verify 状态桥接器。 */
    private final Verifier verifier;
    /** 同步事务执行器。 */
    private final SyncTransactionExecutor transactionExecutor;
    /** 可恢复分段清理执行器。 */
    private final ItemCleanExecutor itemCleanExecutor;
    /** 对象清理模式解析器。 */
    private final CleanModeResolver cleanModeResolver;
    /** 代码级转储定义索引。 */
    private final TransferInstanceRegistry transferInstanceRegistry;
    /** 根对象 ID 编解码器。 */
    private final RootIdsCodec rootIdsCodec;
    /** 同步对象读取器。 */
    private final SyncReader reader;
    /** 同步对象写入器。 */
    private final SyncWriter writer;
    /** Batch 固定大小执行线程池。 */
    private final ExecutorService batchExecutionExecutor;
    /** Batch 从领取时刻起允许执行的超时毫秒数。 */
    private final long executionTimeoutMillis;
    /** 本机批次执行尝试，按 batchId 去重。 */
    private final Map<Long, BatchExecutionAttempt> attempts =
            new ConcurrentHashMap<Long, BatchExecutionAttempt>();
    /** 空闲等待通知锁。 */
    private final Object idleMonitor = new Object();

    /** 创建批次执行器。 */
    public BatchExecutor(ControlService controlService, Verifier verifier,
            SyncTransactionExecutor transactionExecutor, ItemCleanExecutor itemCleanExecutor,
            CleanModeResolver cleanModeResolver,
            TransferInstanceRegistry transferInstanceRegistry, RootIdsCodec rootIdsCodec,
            SyncReader reader, SyncWriter writer) {
        this(controlService, verifier, transactionExecutor, itemCleanExecutor, cleanModeResolver,
                transferInstanceRegistry, rootIdsCodec, reader, writer, 1, 60);
    }

    /** 创建带固定线程数和 Batch 超时配置的批次执行器。 */
    public BatchExecutor(ControlService controlService, Verifier verifier,
            SyncTransactionExecutor transactionExecutor, ItemCleanExecutor itemCleanExecutor,
            CleanModeResolver cleanModeResolver,
            TransferInstanceRegistry transferInstanceRegistry, RootIdsCodec rootIdsCodec,
            SyncReader reader, SyncWriter writer, int threadNum,
            int executionTimeoutMinutes) {
        this(controlService, verifier, transactionExecutor, itemCleanExecutor, cleanModeResolver,
                transferInstanceRegistry, rootIdsCodec, reader, writer,
                Executors.newFixedThreadPool(Math.max(1, threadNum)), executionTimeoutMinutes);
    }

    /** 创建可注入线程池的批次执行器，供包内测试验证异常边界。 */
    BatchExecutor(ControlService controlService, Verifier verifier,
            SyncTransactionExecutor transactionExecutor, ItemCleanExecutor itemCleanExecutor,
            CleanModeResolver cleanModeResolver,
            TransferInstanceRegistry transferInstanceRegistry, RootIdsCodec rootIdsCodec,
            SyncReader reader, SyncWriter writer,
            ExecutorService batchExecutionExecutor, int executionTimeoutMinutes) {
        this.controlService = controlService;
        this.verifier = verifier;
        this.transactionExecutor = transactionExecutor;
        this.itemCleanExecutor = itemCleanExecutor;
        this.cleanModeResolver = cleanModeResolver;
        this.transferInstanceRegistry = transferInstanceRegistry;
        this.rootIdsCodec = rootIdsCodec;
        this.reader = reader;
        this.writer = writer;
        this.batchExecutionExecutor = batchExecutionExecutor;
        this.executionTimeoutMillis = TimeUnit.MINUTES.toMillis(executionTimeoutMinutes);
    }

    /**
     * 阻塞执行一轮已领取 Batch，内部完成并行提交、逐批等待和超时 fencing。
     *
     * @param claimedBatches 已领取批次
     * @param workerId 当前执行节点
     */
    public void execute(List<BatchControl> claimedBatches, String workerId) {
        if (CollectionUtils.isEmpty(claimedBatches)) {
            return;
        }
        List<BatchExecutionAttempt> roundAttempts = new ArrayList<BatchExecutionAttempt>();
        for (BatchControl batch : claimedBatches) {
            BatchExecutionAttempt attempt = submit(batch, workerId);
            if (Objects.nonNull(attempt)) {
                roundAttempts.add(attempt);
            }
        }
        for (BatchExecutionAttempt attempt : roundAttempts) {
            waitExecutionFinished(attempt);
        }
    }

    /** 判断本机是否仍有排队中或物理执行中的 Batch。 */
    public boolean hasActiveWork() {
        // 已启动任务由 Callable finally 释放，未启动的排队任务由 watchdog 在取消成功后释放。
        return !attempts.isEmpty();
    }

    /**
     * 有界等待本机 Batch 物理执行和排队任务全部空闲。
     *
     * @param timeout 等待时长
     * @param unit 时间单位
     * @return true 表示已空闲
     */
    public boolean awaitIdle(long timeout, TimeUnit unit) {
        long deadlineNanos = System.nanoTime() + unit.toNanos(timeout);
        synchronized (idleMonitor) {
            while (hasActiveWork()) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    return false;
                }
                try {
                    TimeUnit.NANOSECONDS.timedWait(idleMonitor, remainingNanos);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return true;
        }
    }

    /** 关闭 Batch 执行线程池。 */
    public void shutdown() {
        batchExecutionExecutor.shutdown();
    }

    /** 提交单个 Batch，并按 batchId 复用本机已有执行尝试。 */
    private BatchExecutionAttempt submit(BatchControl batch, String workerId) {
        if (Objects.isNull(batch) || Objects.isNull(batch.getId())) {
            return null;
        }
        BatchExecutionAttempt created = new BatchExecutionAttempt(batch, workerId,
                batch.getClaimTime(), resolveExecutionDeadlineMillis(batch));
        BatchExecutionAttempt existing = attempts.putIfAbsent(batch.getId(), created);
        if (Objects.nonNull(existing)) {
            return existing;
        }
        try {
            created.setFuture(batchExecutionExecutor.submit(createBatchExecution(created)));
            return created;
        } catch (RuntimeException e) {
            // 提交失败时 Callable 不会进入 finally，必须主动删除去重记录并按原 owner 落技术失败。
            attempts.remove(batch.getId(), created);
            markSubmitFailed(batch, workerId, e);
            notifyIdleWaiters();
            return null;
        }
    }

    /** 创建带启动门闩、物理活跃跟踪和幂等条件删除的单 Batch Callable。 */
    private Callable<Void> createBatchExecution(final BatchExecutionAttempt attempt) {
        return new Callable<Void>() {
            /** 执行单 Batch 状态机，并只在 Callable 真实退出时释放本机记录。 */
            @Override
            public Void call() {
                // watchdog 可能已取消排队 Future；未抢到启动权时不得再执行，也不能重复释放。
                if (!attempt.tryStart()) {
                    return null;
                }
                attempt.markPhysicalActive();
                long startMillis = System.currentTimeMillis();
                BatchControl batch = attempt.getBatch();
                LOGGER.info("数据转储批次开始执行，taskId={},batchId={},transferKey={},workerId={},claimTime={}",
                        batch.getTaskId(), batch.getId(), batch.getModule(), attempt.getWorkerId(),
                        attempt.getClaimTime());
                try {
                    executeClaimedBatch(batch, attempt.getWorkerId(), attempt.getClaimTime(), attempt);
                    return null;
                } finally {
                    LOGGER.info("数据转储批次执行结束，taskId={},batchId={},transferKey={},workerId={},claimTime={},cost={}",
                            batch.getTaskId(), batch.getId(), batch.getModule(), attempt.getWorkerId(),
                            attempt.getClaimTime(), System.currentTimeMillis() - startMillis);
                    cleanupAttempt(attempt);
                }
            }
        };
    }

    /** 等待单个 Batch 执行完成，异常只记录并继续当前轮次。 */
    private void waitExecutionFinished(BatchExecutionAttempt attempt) {
        Future<Void> future = attempt.awaitFuture();
        if (Objects.isNull(future)) {
            return;
        }
        try {
            if (future.isDone()) {
                future.get();
                return;
            }
            long remainingMillis = attempt.getDeadlineMillis() - System.currentTimeMillis();
            if (remainingMillis <= 0L) {
                handleExecutionTimeout(attempt);
                return;
            }
            future.get(remainingMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            handleExecutionTimeout(attempt);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            LOGGER.warn("等待数据转储批次执行时线程被中断，batchId={}", attempt.getBatchId(), e);
        } catch (ExecutionException e) {
            LOGGER.warn("数据转储批次执行异常结束，batchId={}", attempt.getBatchId(), e);
        } catch (RuntimeException e) {
            LOGGER.warn("数据转储批次执行等待异常，batchId={}", attempt.getBatchId(), e);
        }
    }

    /** 计算 Batch 从领取时刻开始允许执行到的绝对截止时间。 */
    private long resolveExecutionDeadlineMillis(BatchControl batch) {
        Timestamp claimTime = batch.getClaimTime();
        long startMillis = Objects.isNull(claimTime) ? System.currentTimeMillis() : claimTime.getTime();
        return startMillis + executionTimeoutMillis;
    }

    /** 取消超时 Future，并按当前状态和执行阶段通过原 owner CAS fencing 为 FAILED。 */
    private void handleExecutionTimeout(BatchExecutionAttempt attempt) {
        Future<Void> future = attempt.getFuture();
        boolean cancelled = future.cancel(true);
        if (!cancelled && future.isDone()) {
            return;
        }
        boolean cleanupBeforeStart = cancelled && attempt.claimCleanupBeforeStart();
        BatchExecutionPhase timeoutPhase = resolveTimeoutPhase(attempt);
        boolean marked = controlService.updateBatchStatusByOwner(attempt.getBatchId(),
                attempt.getWorkerId(), attempt.getClaimTime(), timeoutPhase.getExpectedStatus(),
                BatchStatus.FAILED, timeoutPhase.getFailStage(), "批次执行超时");
        LOGGER.warn("数据转储批次执行超时，已取消Future并按执行阶段尝试标记FAILED，batchId={},status={},failStage={},marked={}",
                attempt.getBatchId(), timeoutPhase.getExpectedStatus(), timeoutPhase.getFailStage(), marked);
        // Future 取消成功且 Callable 尚未抢到启动权时，线程池不会执行 finally，需由 watchdog 补做清理。
        if (cleanupBeforeStart) {
            cleanupAttempt(attempt);
        }
    }

    /** 优先读取当前 owner 的持久化状态，并结合 attempt 阶段区分 Cleaner 与状态更新。 */
    private BatchExecutionPhase resolveTimeoutPhase(BatchExecutionAttempt attempt) {
        BatchControl currentBatch = controlService.getBatch(attempt.getBatchId());
        if (isSameOwner(currentBatch, attempt)) {
            BatchStatus currentStatus = parseBatchStatus(currentBatch.getStatus());
            if (currentStatus != null) {
                return BatchExecutionPhase.forTimeout(currentStatus, attempt.getFailStage());
            }
        }
        return new BatchExecutionPhase(attempt.getExpectedStatus(), attempt.getFailStage());
    }

    /** 判断持久化批次是否仍属于当前执行尝试。 */
    private boolean isSameOwner(BatchControl batch, BatchExecutionAttempt attempt) {
        return batch != null && Objects.equals(batch.getWorkerId(), attempt.getWorkerId())
                && Objects.equals(batch.getClaimTime(), attempt.getClaimTime());
    }

    /** 安全解析批次状态，未知状态回退到 attempt 已记录阶段。 */
    private BatchStatus parseBatchStatus(String status) {
        try {
            return StringUtils.hasText(status) ? BatchStatus.valueOf(status) : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** 创建严格晚于原领取时间的超时 CAS 边界。 */
    static Timestamp createStrictTimeoutBoundary(Timestamp claimTime, long currentTimeMillis) {
        long boundaryMillis = currentTimeMillis;
        if (Objects.nonNull(claimTime) && boundaryMillis <= claimTime.getTime()) {
            boundaryMillis = claimTime.getTime() + 1L;
        }
        return new Timestamp(boundaryMillis);
    }

    /** 将线程池提交异常按原 owner CAS 标记为稳定可诊断的同步技术失败。 */
    private void markSubmitFailed(BatchControl batch, String workerId, RuntimeException failure) {
        String reason = SUBMIT_FAILURE_PREFIX + failure.getClass().getSimpleName();
        boolean marked = controlService.updateBatchStatusByOwner(batch.getId(), workerId,
                batch.getClaimTime(), BatchStatus.RUNNING, BatchStatus.FAILED, FailStage.SYNC, reason);
        LOGGER.warn("数据转储批次提交失败，已尝试标记FAILED，batchId={},marked={},reason={}",
                batch.getId(), marked, reason);
    }

    /** 唤醒等待 BatchExecutor 空闲的线程。 */
    private void notifyIdleWaiters() {
        synchronized (idleMonitor) {
            idleMonitor.notifyAll();
        }
    }

    /** 幂等释放 Batch attempt，条件删除避免旧 Callable finally 误删新一轮同 batchId 尝试。 */
    private void cleanupAttempt(BatchExecutionAttempt attempt) {
        if (attempt.cleanup()) {
            attempts.remove(attempt.getBatchId(), attempt);
            notifyIdleWaiters();
        }
    }

    /**
     * 执行已领取批次。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     */
    void executeClaimedBatch(final BatchControl batch, final String workerId, final Timestamp claimTime) {
        executeClaimedBatch(batch, workerId, claimTime, null);
    }

    /** 执行已领取批次，并为异步 attempt 持续记录当前超时失败阶段。 */
    private void executeClaimedBatch(final BatchControl batch, final String workerId,
            final Timestamp claimTime, BatchExecutionAttempt attempt) {
        long batchStartMillis = System.currentTimeMillis();
        BatchControl currentBatch = verifyOwnershipForCurrentBatch(batch, workerId, claimTime);
        // 批次领取后输出开始日志，totalBatchCount 来自控制账本。
        logBatchStartedFromLedger(currentBatch);
        String currentStage = null;
        long stageStart = 0L;
        try {
            if (BatchStatus.RUNNING.name().equals(currentBatch.getStatus())) {
                currentStage = TransferProgressLogger.STAGE_SYNC;
                stageStart = System.currentTimeMillis();
                updateAttemptPhase(attempt, BatchStatus.RUNNING, FailStage.SYNC);
                runSyncStage(batch, workerId, claimTime);
                currentBatch = controlService.getBatch(batch.getId());
                TransferProgressLogger.logStageCompleted(batch.getTaskId(), batch.getId(),
                        TransferProgressLogger.STAGE_SYNC, "SUCCESS",
                        safeListItems(batch.getId()),
                        System.currentTimeMillis() - stageStart);
            }
            if (BatchStatus.SYNC_DONE.name().equals(currentBatch.getStatus())) {
                currentStage = TransferProgressLogger.STAGE_VERIFY;
                stageStart = System.currentTimeMillis();
                updateAttemptPhase(attempt, BatchStatus.SYNC_DONE, FailStage.VERIFY);
                runVerifyStage(currentBatch, workerId, claimTime);
                currentBatch = controlService.getBatch(batch.getId());
                TransferProgressLogger.logStageCompleted(batch.getTaskId(), batch.getId(),
                        TransferProgressLogger.STAGE_VERIFY, "PASSED",
                        safeListItems(batch.getId()),
                        System.currentTimeMillis() - stageStart);
            }
            if (BatchStatus.VERIFY_DONE.name().equals(currentBatch.getStatus())) {
                updateAttemptPhase(attempt, BatchStatus.VERIFY_DONE, FailStage.STATUS_UPDATE);
                currentStage = TransferProgressLogger.STAGE_CLEAN;
                stageStart = System.currentTimeMillis();
                if (hasPendingInlineClean(currentBatch.getId())) {
                    runInlineCleanStage(currentBatch, workerId, claimTime);
                    currentBatch = controlService.getBatch(batch.getId());
                } else if (!hasPendingScheduledClean(currentBatch.getId())) {
                    runCleanDoneStage(currentBatch, workerId, claimTime);
                    currentBatch = controlService.getBatch(batch.getId());
                    // 无待清理对象时输出 Clean 阶段完成或跳过日志。
                    logCleanStageResult(batch.getTaskId(), batch.getId(),
                            safeListItems(batch.getId()),
                            System.currentTimeMillis() - stageStart);
                }
            }
            if (BatchStatus.CLEANING.name().equals(currentBatch.getStatus())) {
                updateAttemptPhase(attempt, BatchStatus.CLEANING, FailStage.INLINE_CLEAN);
                currentStage = TransferProgressLogger.STAGE_CLEAN;
                stageStart = System.currentTimeMillis();
                runCleaningStage(currentBatch, workerId, claimTime, attempt);
                currentBatch = controlService.getBatch(batch.getId());
                // 只有当 CLEANING → CLEAN_DONE 时才输出 Clean 阶段完成日志，
                // 仍有 Scheduled Clean 待处理时批次停留在 CLEANING，由 TaskEngine 后续聚合。
                if (BatchStatus.CLEAN_DONE.name().equals(currentBatch.getStatus())) {
                    logCleanStageResult(batch.getTaskId(), batch.getId(),
                            safeListItems(batch.getId()),
                            System.currentTimeMillis() - stageStart);
                }
            }
            if (BatchStatus.CLEAN_DONE.name().equals(currentBatch.getStatus())) {
                updateAttemptPhase(attempt, BatchStatus.CLEAN_DONE, FailStage.STATUS_UPDATE);
                // runDoneStage 是最终状态推进，不属于 SYNC/VERIFY/CLEAN 阶段。
                currentStage = null;
                runDoneStage(currentBatch, workerId, claimTime);
            }
            // Batch 最终汇总日志。
            currentBatch = controlService.getBatch(batch.getId());
            TransferProgressLogger.logBatchCompleted(currentBatch,
                    safeListItems(batch.getId()),
                    System.currentTimeMillis() - batchStartMillis);
        } catch (RuntimeException e) {
            // 阶段失败：输出阶段失败和 Batch 汇总日志，日志查询异常不得覆盖原始失败。
            try {
                BatchControl failedBatch = controlService.getBatch(batch.getId());
                if (currentStage != null) {
                    List<ItemControl> failedItems = safeListItems(batch.getId());
                    int failedCount = countFailedItems(failedItems, currentStage);
                    int retryCount = Objects.nonNull(failedBatch) && Objects.nonNull(failedBatch.getRetryCount())
                            ? failedBatch.getRetryCount() : 0;
                    String reason = Objects.nonNull(failedBatch) ? failedBatch.getFailReason() : failureMessage(e);
                    TransferProgressLogger.logStageFailed(batch.getTaskId(), batch.getId(),
                            currentStage, failedCount, retryCount, reason);
                }
                TransferProgressLogger.logBatchCompleted(failedBatch,
                        safeListItems(batch.getId()),
                        System.currentTimeMillis() - batchStartMillis);
            } catch (RuntimeException logEx) {
                LOGGER.warn("转储批次失败日志输出异常，batchId={}", batch.getId(), logEx);
            }
            throw e;
        }
    }

    /** 安全查询批次 Item 列表，查询异常时返回空列表，确保日志输出不影响执行流程。 */
    private List<ItemControl> safeListItems(Long batchId) {
        try {
            return controlService.listItems(batchId);
        } catch (RuntimeException e) {
            LOGGER.debug("查询批次Item列表异常，返回空列表用于日志输出，batchId={}", batchId, e);
            return Collections.emptyList();
        }
    }

    /** 从控制账本读取任务总批次数并输出 Batch 开始日志。 */
    private void logBatchStartedFromLedger(BatchControl batch) {
        if (Objects.isNull(batch)) {
            return;
        }
        // 日志查询异常不得阻塞批次执行，降级为 totalBatchCount=0。
        int totalBatchCount = 0;
        try {
            TaskControl task = controlService.getTask(batch.getTaskId());
            if (Objects.nonNull(task) && Objects.nonNull(task.getTotalBatchCount())) {
                totalBatchCount = task.getTotalBatchCount();
            }
        } catch (RuntimeException e) {
            LOGGER.debug("查询任务总批次数异常，降级为0，taskId={}", batch.getTaskId(), e);
        }
        int rootObjectCount = countRootIds(batch.getRootIds());
        int batchNo = Objects.nonNull(batch.getBatchNo()) ? batch.getBatchNo() : 0;
        TransferProgressLogger.logBatchStarted(batch.getTaskId(), batch.getId(),
                batchNo, totalBatchCount, rootObjectCount);
    }

    /** 统计根对象 ID 数量。 */
    private int countRootIds(String rootIds) {
        return StringUtils.hasText(rootIds) ? rootIds.split(",").length : 0;
    }

    /** 输出 Clean 阶段完成或跳过日志，全部 Item 为 SKIPPED 时输出跳过。 */
    private void logCleanStageResult(Long taskId, Long batchId, List<ItemControl> items, long elapsedMs) {
        if (allItemsSkipped(items)) {
            TransferProgressLogger.logStageSkipped(taskId, batchId,
                    TransferProgressLogger.STAGE_CLEAN, "CLEAN_DISABLED");
        } else {
            TransferProgressLogger.logStageCompleted(taskId, batchId,
                    TransferProgressLogger.STAGE_CLEAN, "SUCCESS", items, elapsedMs);
        }
    }

    /** 判断全部 Item 清理状态均为 SKIPPED，表示清理已关闭。 */
    private boolean allItemsSkipped(List<ItemControl> items) {
        if (CollectionUtils.isEmpty(items)) {
            return false;
        }
        for (ItemControl item : items) {
            if (Objects.nonNull(item) && !ItemCleanStatus.SKIPPED.name().equals(item.getCleanStatus())) {
                return false;
            }
        }
        return true;
    }

    /** 按阶段统计失败 Item 数。 */
    private int countFailedItems(List<ItemControl> items, String stage) {
        if (CollectionUtils.isEmpty(items)) {
            return 0;
        }
        int count = 0;
        for (ItemControl item : items) {
            if (Objects.isNull(item)) {
                continue;
            }
            if (TransferProgressLogger.STAGE_SYNC.equals(stage)
                    && ItemSyncStatus.FAILED.name().equals(item.getSyncStatus())) {
                count++;
            } else if (TransferProgressLogger.STAGE_VERIFY.equals(stage)
                    && ItemVerifyStatus.FAILED.name().equals(item.getVerifyStatus())) {
                count++;
            } else if (TransferProgressLogger.STAGE_CLEAN.equals(stage)
                    && ItemCleanStatus.FAILED.name().equals(item.getCleanStatus())) {
                count++;
            }
        }
        return count;
    }

    /** attempt 存在时更新其当前持久化状态和失败阶段。 */
    private void updateAttemptPhase(BatchExecutionAttempt attempt,
            BatchStatus expectedStatus, FailStage failStage) {
        if (attempt != null) {
            attempt.updatePhase(expectedStatus, failStage);
        }
    }

    /** 本机单 Batch 执行尝试，绑定 owner、领取时间、Future、截止时间和物理活跃状态。 */
    private static final class BatchExecutionAttempt {
        private final BatchControl batch;
        private final String workerId;
        private final Timestamp claimTime;
        private final long deadlineMillis;
        private final AtomicBoolean physicalActive = new AtomicBoolean(false);
        private final AtomicBoolean started = new AtomicBoolean(false);
        private final AtomicBoolean cleaned = new AtomicBoolean(false);
        private volatile BatchStatus expectedStatus;
        private volatile FailStage failStage;
        private volatile Future<Void> future;

        /** 创建不可变 owner 语义的执行尝试。 */
        private BatchExecutionAttempt(BatchControl batch, String workerId,
                Timestamp claimTime, long deadlineMillis) {
            this.batch = batch;
            this.workerId = workerId;
            this.claimTime = claimTime;
            this.deadlineMillis = deadlineMillis;
            BatchExecutionPhase initialPhase = BatchExecutionPhase.forTimeout(
                    parseInitialStatus(batch), null);
            this.expectedStatus = initialPhase.getExpectedStatus();
            this.failStage = initialPhase.getFailStage();
        }

        /** 从提交快照安全解析初始状态。 */
        private static BatchStatus parseInitialStatus(BatchControl batch) {
            if (batch == null || batch.getStatus() == null) {
                return BatchStatus.RUNNING;
            }
            try {
                return BatchStatus.valueOf(batch.getStatus());
            } catch (IllegalArgumentException ignored) {
                return BatchStatus.RUNNING;
            }
        }

        /** 发布提交后 Future。 */
        private void setFuture(Future<Void> future) { this.future = future; }
        /** 等待提交线程发布 Future。 */
        private Future<Void> awaitFuture() {
            while (Objects.isNull(future) && attemptsPending()) {
                Thread.yield();
            }
            return future;
        }
        /** Future 尚未发布时保持短暂等待。 */
        private boolean attemptsPending() { return Objects.isNull(future); }
        /** 标记 Callable 已物理进入。 */
        private void markPhysicalActive() { physicalActive.set(true); }
        /** 只有真正进入 Callable 的线程才能取得执行权。 */
        private boolean tryStart() { return started.compareAndSet(false, true); }
        /** 标记 Callable 已物理退出。 */
        private void markPhysicalInactive() { physicalActive.set(false); }
        /** 由 watchdog 取得尚未启动 attempt 的清理权。 */
        private boolean claimCleanupBeforeStart() { return started.compareAndSet(false, true); }
        /** 保证 attempt 资源释放只发生一次。 */
        private boolean cleanup() {
            if (!cleaned.compareAndSet(false, true)) {
                return false;
            }
            markPhysicalInactive();
            return true;
        }
        /** 返回是否物理活跃。 */
        private boolean isPhysicalActive() { return physicalActive.get(); }
        /** 更新当前执行阶段，供超时线程选择 owner CAS 条件。 */
        private void updatePhase(BatchStatus expectedStatus, FailStage failStage) {
            this.expectedStatus = expectedStatus;
            this.failStage = failStage;
        }
        /** 获取批次。 */
        private BatchControl getBatch() { return batch; }
        /** 获取批次 ID。 */
        private Long getBatchId() { return batch.getId(); }
        /** 获取 workerId。 */
        private String getWorkerId() { return workerId; }
        /** 获取领取时间。 */
        private Timestamp getClaimTime() { return claimTime; }
        /** 获取绝对截止时间。 */
        private long getDeadlineMillis() { return deadlineMillis; }
        /** 获取 Future。 */
        private Future<Void> getFuture() { return future; }
        /** 获取当前期望持久化状态。 */
        private BatchStatus getExpectedStatus() { return expectedStatus; }
        /** 获取当前失败阶段。 */
        private FailStage getFailStage() { return failStage; }
    }

    /** Batch 超时 owner CAS 所需的当前状态和失败阶段快照。 */
    private static final class BatchExecutionPhase {
        private final BatchStatus expectedStatus;
        private final FailStage failStage;

        /** 创建不可变超时阶段快照。 */
        private BatchExecutionPhase(BatchStatus expectedStatus, FailStage failStage) {
            this.expectedStatus = expectedStatus;
            this.failStage = failStage;
        }

        /** 按持久化状态解析默认阶段，CLEANING 保留 attempt 对 Cleaner/状态更新的细分。 */
        private static BatchExecutionPhase forTimeout(BatchStatus status, FailStage attemptStage) {
            if (BatchStatus.SYNC_DONE.equals(status)) {
                return new BatchExecutionPhase(status, FailStage.VERIFY);
            }
            if (BatchStatus.VERIFY_DONE.equals(status) || BatchStatus.CLEAN_DONE.equals(status)) {
                return new BatchExecutionPhase(status, FailStage.STATUS_UPDATE);
            }
            if (BatchStatus.CLEANING.equals(status)) {
                FailStage stage = FailStage.STATUS_UPDATE.equals(attemptStage)
                        ? FailStage.STATUS_UPDATE : FailStage.INLINE_CLEAN;
                return new BatchExecutionPhase(status, stage);
            }
            return new BatchExecutionPhase(BatchStatus.RUNNING, FailStage.SYNC);
        }

        /** 获取 owner CAS 原状态。 */
        private BatchStatus getExpectedStatus() { return expectedStatus; }
        /** 获取超时失败阶段。 */
        private FailStage getFailStage() { return failStage; }
    }

    /**
     * 执行业务模块同步。
     *
     * @param batch 批次控制记录
     * @return 同步结果
     */
    /** 将稳定 Batch 范围转换为一次完整关联数据转储。 */
    SyncResult transfer(BatchControl batch) {
        if (Objects.isNull(batch)) {
            return SyncResult.failure(null, "批次不能为空");
        }
        TransferInstance<?> transferInstance = resolveTransferInstance(batch);
        if (Objects.isNull(transferInstance)) {
            return SyncResult.failure(batch.getRootObjectType(),
                    "未找到匹配的转储定义，transferKey=" + batch.getModule());
        }
        String validationError = validateRootObject(batch, transferInstance);
        if (StringUtils.hasText(validationError)) {
            return SyncResult.failure(resolveRootObjectType(transferInstance), validationError);
        }
        List<Long> rootIds;
        try {
            rootIds = rootIdsCodec.decode(batch.getRootIds());
        } catch (RuntimeException e) {
            return SyncResult.failure(resolveRootObjectType(transferInstance),
                    "批次根对象ID解析失败：" + e.getMessage());
        }
        if (CollectionUtils.isEmpty(rootIds)) {
            return SyncResult.failure(resolveRootObjectType(transferInstance),
                    "批次根对象ID不能为空");
        }
        SyncRequest request = SyncRequest.of(batch.getId(), batch.getTaskId(),
                ROOT_FILTER_COLUMN, new LinkedHashSet<Long>(rootIds));
        return executeTransferGraph(transferInstance, request);
    }

    /** 从主对象请求开始执行全部可达对象关系。 */
    private SyncResult executeTransferGraph(TransferInstance<?> transferInstance,
            SyncRequest rootRequest) {
        String validationError = validateTransfer(transferInstance, rootRequest);
        String rootObjectType = resolveRootObjectType(transferInstance);
        if (StringUtils.hasText(validationError)) {
            return SyncResult.failure(rootObjectType, validationError);
        }
        RelationExecutionContext context = new RelationExecutionContext(
                transferInstance, rootRequest);
        while (context.hasWork()) {
            RelationStepResult result = context.next().execute(context);
            if (result.hasFailure()) {
                return result.failure;
            }
        }
        return SyncResult.success(rootObjectType);
    }

    /** 执行单个关系节点，并在递归关系中筛除已经访问的对象。 */
    private ObjectExecutionResult executeObject(RelationWorkItem workItem,
            RelationExecutionContext context) {
        TransferObjectDefinition<?> definition = workItem.relation.definition();
        boolean cleanEnabled = context.cleanEnabled(workItem.relation);
        if (!workItem.recursive) {
            return executeObject(definition, workItem.request, null, cleanEnabled);
        }
        return executeObject(definition, workItem.request,
                record -> context.visit(definition.getObjectType(), record.getId()), cleanEnabled);
    }

    /** 执行单个对象的读取、写入、数量校验和 Item 落账。 */
    private ObjectExecutionResult executeObject(TransferObjectDefinition<?> definition,
            SyncRequest request, RecordSelector selector, boolean cleanEnabled) {
        String validationError = validateObjectExecution(definition, request);
        if (StringUtils.hasText(validationError)) {
            return ObjectExecutionResult.failure(resolveObjectType(definition), validationError);
        }
        SyncReadResult readResult = reader.read(SyncReadRequest.of(definition, request));
        if (readResult.hasFailure()) {
            return handleReadFailure(definition, request, readResult, cleanEnabled);
        }
        SyncReadResult effectiveReadResult = selectRecords(definition, readResult, selector);
        if (effectiveReadResult.hasFailure()) {
            return ObjectExecutionResult.failure(definition.getObjectType(),
                    effectiveReadResult.getFailReason());
        }
        if (selector != null && effectiveReadResult.getReadCount() == 0) {
            return ObjectExecutionResult.skipped(definition.getObjectType());
        }
        return writeAndRecord(definition, request, effectiveReadResult, cleanEnabled);
    }

    /** 将读取失败写入 Item 账本并返回对象失败结果。 */
    private ObjectExecutionResult handleReadFailure(TransferObjectDefinition<?> definition,
            SyncRequest request, SyncReadResult readResult, boolean cleanEnabled) {
        SyncWriteResult writeResult = SyncWriteResult.failure(0, readResult.getFailReason());
        Long itemId = recordItem(definition, request, readResult, writeResult,
                ItemSyncStatus.FAILED, readResult.getFailReason(), cleanEnabled);
        if (itemId == null) {
            return ObjectExecutionResult.failure(definition.getObjectType(),
                    definition.getObjectType() + "对象明细记录失败");
        }
        return ObjectExecutionResult.failure(definition.getObjectType(), readResult.getFailReason());
    }

    /** 写入读取结果，校验数量并创建 Item 账本记录。 */
    private ObjectExecutionResult writeAndRecord(TransferObjectDefinition<?> definition,
            SyncRequest request, SyncReadResult readResult, boolean cleanEnabled) {
        SyncWriteResult writeResult = writer.write(
                SyncWriteRequest.of(definition, request, readResult.getRecords()));
        String failReason = resolveSyncFailReason(definition, readResult, writeResult);
        ItemSyncStatus syncStatus = StringUtils.hasText(failReason)
                ? ItemSyncStatus.FAILED : ItemSyncStatus.SUCCESS;
        Long itemId = recordItem(definition, request, readResult, writeResult,
                syncStatus, failReason, cleanEnabled);
        if (itemId == null) {
            return ObjectExecutionResult.failure(definition.getObjectType(),
                    definition.getObjectType() + "对象明细记录失败");
        }
        if (ItemSyncStatus.FAILED.equals(syncStatus)) {
            return ObjectExecutionResult.failure(definition.getObjectType(), failReason);
        }
        return ObjectExecutionResult.success(definition.getObjectType(),
                readResult.getRecords());
    }

    /** 筛选递归关系尚未访问的记录。 */
    private SyncReadResult selectRecords(TransferObjectDefinition<?> definition,
            SyncReadResult readResult, RecordSelector selector) {
        if (selector == null) {
            return readResult;
        }
        List<TransferRecord> selectedRecords = new ArrayList<TransferRecord>();
        List<Long> selectedObjectIds = new ArrayList<Long>();
        try {
            if (!CollectionUtils.isEmpty(readResult.getRecords())) {
                for (TransferRecord record : readResult.getRecords()) {
                    Long objectId = record == null ? null : record.getId();
                    if (objectId == null) {
                        return SyncReadResult.failure(
                                definition.getObjectType() + "筛选后结果ID无法解析");
                    }
                    if (selector.select(record)) {
                        selectedRecords.add(record);
                        selectedObjectIds.add(objectId);
                    }
                }
            }
            return SyncReadResult.success(selectedRecords, selectedObjectIds);
        } catch (RuntimeException e) {
            return SyncReadResult.failure(definition.getObjectType()
                    + "对象记录筛选失败：" + e.getClass().getSimpleName());
        }
    }

    /** 校验一次对象同步所需的定义和过滤范围。 */
    private String validateObjectExecution(TransferObjectDefinition<?> definition,
            SyncRequest request) {
        if (definition == null) { return "同步定义不能为空"; }
        if (!StringUtils.hasText(definition.getObjectType())) { return "同步对象类型不能为空"; }
        if (!StringUtils.hasText(definition.getTableName())) {
            return definition.getObjectType() + "同步表名不能为空";
        }
        if (definition.getRecordClass() == null) {
            return definition.getObjectType() + "同步实体类型不能为空";
        }
        if (request == null) { return definition.getObjectType() + "同步请求不能为空"; }
        if (request.getBatchId() == null) { return definition.getObjectType() + "同步批次不能为空"; }
        if (!StringUtils.hasText(request.getFilterColumn())) {
            return definition.getObjectType() + "同步过滤列名不能为空";
        }
        if (CollectionUtils.isEmpty(request.getValues())) {
            return definition.getObjectType() + "同步过滤值不能为空";
        }
        return null;
    }

    /** 统一解析 Writer 失败和读写数量不一致。 */
    private String resolveSyncFailReason(TransferObjectDefinition<?> definition,
            SyncReadResult readResult, SyncWriteResult writeResult) {
        if (writeResult.hasFailure()) { return writeResult.getFailReason(); }
        if (readResult.getReadCount() != writeResult.getWriteCount()) {
            return definition.getObjectType() + "同步数量不一致：readCount="
                    + readResult.getReadCount() + ", writeCount=" + writeResult.getWriteCount();
        }
        return null;
    }

    /** 创建对象同步 Item，ID 继续由 ControlService 分配。 */
    private Long recordItem(TransferObjectDefinition<?> definition, SyncRequest request,
            SyncReadResult readResult, SyncWriteResult writeResult,
            ItemSyncStatus syncStatus, String failReason, boolean cleanEnabled) {
        ItemControl item = new ItemControl();
        item.setTaskId(request.getTaskId());
        item.setBatchId(request.getBatchId());
        item.setObjectType(definition.getObjectType());
        item.setTableName(definition.getTableName());
        item.setObjectIds(joinObjectIds(readResult));
        item.setFilterColumn(request.getFilterColumn());
        item.setFilterValues(joinFilterValues(request));
        item.setReadCount(readResult.getReadCount());
        item.setWriteCount(writeResult.getWriteCount());
        item.setSyncStatus(syncStatus.name());
        item.setFailReason(failReason);
        item.setVerifyStatus(ItemVerifyStatus.NOT_VERIFIED.name());
        item.setCleanStatus(cleanEnabled
                ? ItemCleanStatus.NOT_CLEANED.name() : ItemCleanStatus.SKIPPED.name());
        item.setCreateTime(new Timestamp(System.currentTimeMillis()));
        item.setUpdateTime(new Timestamp(System.currentTimeMillis()));
        try {
            return controlService.createItem(item);
        } catch (RuntimeException e) {
            LOGGER.error("{}对象明细记录失败，taskId={}，batchId={}",
                    definition.getObjectType(), request.getTaskId(), request.getBatchId(), e);
            return null;
        }
    }

    /** 按稳定顺序编码已读取对象 ID。 */
    private String joinObjectIds(SyncReadResult readResult) {
        return CollectionUtils.isEmpty(readResult.getObjectIds())
                ? "" : ObjectIdOrdering.encodeSortedIds(readResult.getObjectIds());
    }

    /** 编码关系过滤值，保留既有逗号分隔格式。 */
    private String joinFilterValues(SyncRequest request) {
        if (request == null || CollectionUtils.isEmpty(request.getValues())) { return ""; }
        StringBuilder values = new StringBuilder();
        for (Object value : request.getValues()) {
            if (values.length() > 0) { values.append(','); }
            values.append(String.valueOf(value));
        }
        return values.toString();
    }

    /** 安全解析定义对象类型。 */
    private String resolveObjectType(TransferObjectDefinition<?> definition) {
        return definition == null ? null : definition.getObjectType();
    }

    /**
     * 从父记录解析子关系或递归关系过滤值。
     * <p>
     * 关系值为 null 或空白字符串都表示“父对象没有该关联”，必须跳过而不是作为过滤值下传：
     * 真实业务库中存在关联列为空串的历史数据（例如归档记录上的空 PROCESS_ID），
     * 而子表过滤列可能是数值列，空串下传会在 JDBC 参数绑定时抛出 NumberFormatException，
     * 导致整个批次 SYNC 失败。空白串与 null 同义，跳过后该父对象不产生子对象读取。
     *
     * @param records 父对象记录集合
     * @param resolver 关系值解析器
     * @return 关系值解析结果
     */
    private ValueResult resolveValues(List<? extends TransferRecord> records,
            Function<TransferRecord, ?> resolver) {
        Set<Object> values = new LinkedHashSet<Object>();
        if (CollectionUtils.isEmpty(records)) { return ValueResult.success(values); }
        try {
            for (TransferRecord record : records) {
                Object value = resolver.apply(record);
                if (isAbsentRelationValue(value)) { continue; }
                values.add(value);
            }
            return ValueResult.success(values);
        } catch (RuntimeException e) {
            return ValueResult.failure("关系值解析失败：" + e.getClass().getSimpleName());
        }
    }

    /**
     * 判断关系值是否表示“无关联”。
     * <p>
     * null 与空白字符串等价，均视为无关联；其余值原样保留，
     * 由 Reader 按子表过滤列的真实类型绑定参数。
     *
     * @param value 关系值
     * @return true 表示应跳过该值
     */
    private boolean isAbsentRelationValue(Object value) {
        if (Objects.isNull(value)) {
            return true;
        }
        if (value instanceof CharSequence) {
            return !StringUtils.hasText(value.toString());
        }
        return false;
    }

    /** 基于父请求创建保持同一 Task 和 Batch 的关系请求。 */
    private SyncRequest requestFrom(SyncRequest source, String filterColumn,
            Set<Object> values) {
        return SyncRequest.ofValues(source.getBatchId(), source.getTaskId(),
                filterColumn, values);
    }

    /** 为对象失败信息补充完整关系路径。 */
    private SyncResult withPath(RelationPathNode path, SyncResult result) {
        return SyncResult.failure(result.getObjectType(),
                path.render() + "：" + result.getFailReason());
    }

    /** 校验关系图根定义和根对象请求。 */
    private String validateTransfer(TransferInstance<?> instance, SyncRequest rootRequest) {
        if (instance == null) { return "转储定义不能为空"; }
        if (instance.rootDefinition() == null) { return "主对象定义不能为空"; }
        if (instance.definitionRelation() == null) { return "完整对象关系不能为空"; }
        if (!Objects.equals(instance.rootDefinition().getObjectType(),
                instance.definitionRelation().definition().getObjectType())) {
            return "对象关系根节点与主对象定义不一致";
        }
        if (rootRequest == null) {
            return instance.rootDefinition().getObjectType() + "主对象同步请求不能为空";
        }
        if (!ROOT_FILTER_COLUMN.equalsIgnoreCase(rootRequest.getFilterColumn())) {
            return instance.rootDefinition().getObjectType() + "主对象必须按ID列执行";
        }
        if (rootRequest.getIds().size() != rootRequest.getValues().size()) {
            return instance.rootDefinition().getObjectType() + "主对象ID必须为Long类型";
        }
        return null;
    }

    /** 关系图执行栈中的抽象步骤。 */
    private abstract class RelationExecutionStep {
        /** 执行当前关系步骤。 */
        abstract RelationStepResult execute(RelationExecutionContext context);
    }

    /** 执行一个 Root、Child 或 Recursive 对象节点。 */
    private final class ObjectRelationStep extends RelationExecutionStep {
        private final RelationWorkItem workItem;

        /** 创建对象执行步骤。 */
        private ObjectRelationStep(RelationWorkItem workItem) { this.workItem = workItem; }

        /** 执行对象节点并调度其后续关系。 */
        @Override
        RelationStepResult execute(RelationExecutionContext context) {
            ObjectExecutionResult result = executeObject(workItem, context);
            if (result.getSyncResult().hasFailure()) {
                return RelationStepResult.failure(withPath(workItem.path, result.getSyncResult()));
            }
            if (result.isExecuted()) {
                context.pushRelations(workItem, result.getRecords());
            }
            return RelationStepResult.success();
        }
    }

    /** 从父记录解析普通子关系并压入对象执行步骤。 */
    private final class ChildRelationStep extends RelationExecutionStep {
        private final RelationWorkItem parent;
        private final List<? extends TransferRecord> parentRecords;
        private final TransferObjectRelation.ChildRelation relation;

        /** 创建普通子关系步骤。 */
        private ChildRelationStep(RelationWorkItem parent,
                List<? extends TransferRecord> parentRecords,
                TransferObjectRelation.ChildRelation relation) {
            this.parent = parent;
            this.parentRecords = parentRecords;
            this.relation = relation;
        }

        /** 解析关系范围并调度子对象。 */
        @Override
        RelationStepResult execute(RelationExecutionContext context) {
            RelationPathNode path = parent.path.child(relation.relation(),
                    relation.childFilterColumn(), false);
            ValueResult values = resolveValues(parentRecords, relation.parentValueResolver());
            if (values.hasFailure()) {
                return RelationStepResult.failure(SyncResult.failure(
                        relation.relation().definition().getObjectType(),
                        path.render() + "：" + values.failReason));
            }
            if (!values.values.isEmpty()) {
                SyncRequest request = requestFrom(parent.request,
                        relation.childFilterColumn(), values.values);
                context.push(new ObjectRelationStep(
                        RelationWorkItem.child(relation.relation(), request, path)));
            }
            return RelationStepResult.success();
        }
    }

    /** 从当前记录解析祖先递归关系并压入对象执行步骤。 */
    private final class RecursiveRelationStep extends RelationExecutionStep {
        private final RelationWorkItem parent;
        private final List<? extends TransferRecord> parentRecords;
        private final TransferObjectRelation.RecursiveRelation relation;

        /** 创建递归关系步骤。 */
        private RecursiveRelationStep(RelationWorkItem parent,
                List<? extends TransferRecord> parentRecords,
                TransferObjectRelation.RecursiveRelation relation) {
            this.parent = parent;
            this.parentRecords = parentRecords;
            this.relation = relation;
        }

        /** 定位祖先节点并调度递归对象。 */
        @Override
        RelationStepResult execute(RelationExecutionContext context) {
            TransferObjectRelation<?, ?> ancestor = parent.path.findAncestor(
                    relation.ancestorDefinition());
            RelationPathNode path = parent.path.child(ancestor,
                    relation.ancestorFilterColumn(), true);
            if (ancestor == null) {
                return RelationStepResult.failure(SyncResult.failure(
                        relation.ancestorDefinition().getObjectType(),
                        path.render() + "：递归目标不在当前执行路径中"));
            }
            ValueResult values = resolveValues(parentRecords, relation.currentValueResolver());
            if (values.hasFailure()) {
                return RelationStepResult.failure(SyncResult.failure(
                        relation.ancestorDefinition().getObjectType(),
                        path.render() + "：" + values.failReason));
            }
            if (!values.values.isEmpty()) {
                SyncRequest request = requestFrom(parent.request,
                        relation.ancestorFilterColumn(), values.values);
                context.push(new ObjectRelationStep(
                        RelationWorkItem.recursive(ancestor, request, path)));
            }
            return RelationStepResult.success();
        }
    }

    /** 保存关系执行栈、递归访问集合和全局清理开关。 */
    private final class RelationExecutionContext {
        private final Deque<RelationExecutionStep> work =
                new ArrayDeque<RelationExecutionStep>();
        private final Set<VisitedIdentity> visited = new LinkedHashSet<VisitedIdentity>();
        private final boolean cleanEnabled;

        /** 以根关系初始化深度优先执行栈和根对象访问集合。 */
        private RelationExecutionContext(TransferInstance<?> transferInstance,
                SyncRequest rootRequest) {
            TransferObjectRelation<?, ?> root = transferInstance.definitionRelation();
            this.cleanEnabled = transferInstance.cleanEnabled();
            for (Long rootId : rootRequest.getIds()) { visit(root.definition().getObjectType(), rootId); }
            push(new ObjectRelationStep(RelationWorkItem.root(root, rootRequest)));
        }

        /** 判断当前关系是否允许后续清理。 */
        private boolean cleanEnabled(TransferObjectRelation<?, ?> relation) {
            return cleanEnabled && !relation.cleanSkipped();
        }

        /** 判断执行栈是否还有工作。 */
        private boolean hasWork() { return !work.isEmpty(); }
        /** 弹出下一个执行步骤。 */
        private RelationExecutionStep next() { return work.pop(); }
        /** 压入一个执行步骤。 */
        private void push(RelationExecutionStep step) { work.push(step); }
        /** 按对象类型和对象 ID 完成递归去重。 */
        private boolean visit(String objectType, Long objectId) {
            return visited.add(new VisitedIdentity(objectType, objectId));
        }

        /** 按声明顺序将递归和普通子关系压入深度优先执行栈。 */
        private void pushRelations(RelationWorkItem parent,
                List<? extends TransferRecord> parentRecords) {
            List<TransferObjectRelation.RecursiveRelation> recursiveRelations =
                    parent.relation.recursiveRelations();
            for (int index = recursiveRelations.size() - 1; index >= 0; index--) {
                push(new RecursiveRelationStep(parent, parentRecords, recursiveRelations.get(index)));
            }
            List<TransferObjectRelation.ChildRelation> childRelations =
                    parent.relation.childRelations();
            for (int index = childRelations.size() - 1; index >= 0; index--) {
                push(new ChildRelationStep(parent, parentRecords, childRelations.get(index)));
            }
        }
    }

    /** 描述一次对象关系执行所需的定义、范围、路径和递归标记。 */
    private static final class RelationWorkItem {
        private final TransferObjectRelation<?, ?> relation;
        private final SyncRequest request;
        private final RelationPathNode path;
        private final boolean recursive;

        /** 创建关系工作项。 */
        private RelationWorkItem(TransferObjectRelation<?, ?> relation, SyncRequest request,
                RelationPathNode path, boolean recursive) {
            this.relation = relation;
            this.request = request;
            this.path = path;
            this.recursive = recursive;
        }

        /** 创建根关系工作项。 */
        private static RelationWorkItem root(TransferObjectRelation<?, ?> relation,
                SyncRequest request) {
            return new RelationWorkItem(relation, request,
                    RelationPathNode.root(relation, request.getFilterColumn()), false);
        }

        /** 创建普通子关系工作项。 */
        private static RelationWorkItem child(TransferObjectRelation<?, ?> relation,
                SyncRequest request, RelationPathNode path) {
            return new RelationWorkItem(relation, request, path, false);
        }

        /** 创建递归关系工作项。 */
        private static RelationWorkItem recursive(TransferObjectRelation<?, ?> relation,
                SyncRequest request, RelationPathNode path) {
            return new RelationWorkItem(relation, request, path, true);
        }
    }

    /** 保存关系路径，用于祖先定位和失败信息路径化。 */
    private static final class RelationPathNode {
        private final RelationPathNode parent;
        private final TransferObjectRelation<?, ?> relation;
        private final String filterColumn;
        private final boolean recursive;

        /** 创建关系路径节点。 */
        private RelationPathNode(RelationPathNode parent, TransferObjectRelation<?, ?> relation,
                String filterColumn, boolean recursive) {
            this.parent = parent;
            this.relation = relation;
            this.filterColumn = filterColumn;
            this.recursive = recursive;
        }

        /** 创建根路径。 */
        private static RelationPathNode root(TransferObjectRelation<?, ?> relation,
                String filterColumn) {
            return new RelationPathNode(null, relation, filterColumn, false);
        }

        /** 创建子路径。 */
        private RelationPathNode child(TransferObjectRelation<?, ?> childRelation,
                String childFilterColumn, boolean childRecursive) {
            return new RelationPathNode(this, childRelation, childFilterColumn, childRecursive);
        }

        /** 在当前路径向上定位递归目标定义。 */
        private TransferObjectRelation<?, ?> findAncestor(TransferObjectDefinition<?> definition) {
            RelationPathNode current = this;
            while (current != null) {
                if (Objects.equals(current.relation.definition().getObjectType(),
                        definition.getObjectType())) { return current.relation; }
                current = current.parent;
            }
            return null;
        }

        /** 渲染从根到当前节点的稳定失败路径。 */
        private String render() {
            List<String> identities = new ArrayList<String>();
            RelationPathNode current = this;
            while (current != null) {
                identities.add(current.identity());
                current = current.parent;
            }
            Collections.reverse(identities);
            return String.join(" -> ", identities);
        }

        /** 渲染单个路径节点。 */
        private String identity() {
            String objectType = relation == null ? "unknown" : relation.definition().getObjectType();
            return objectType + "[" + filterColumn + (recursive ? ",recursive" : "") + "]";
        }
    }

    /** 递归遍历去重键。 */
    private static final class VisitedIdentity {
        private final String objectType;
        private final Long objectId;

        /** 创建递归去重键。 */
        private VisitedIdentity(String objectType, Long objectId) {
            this.objectType = objectType;
            this.objectId = objectId;
        }

        /** 按对象类型和对象 ID 判断相等。 */
        @Override
        public boolean equals(Object value) {
            if (this == value) { return true; }
            if (!(value instanceof VisitedIdentity)) { return false; }
            VisitedIdentity other = (VisitedIdentity) value;
            return Objects.equals(objectType, other.objectType)
                    && Objects.equals(objectId, other.objectId);
        }

        /** 生成对象类型和对象 ID 的组合哈希。 */
        @Override
        public int hashCode() { return Objects.hash(objectType, objectId); }
    }

    /** 关系过滤值解析结果。 */
    private static final class ValueResult {
        private final Set<Object> values;
        private final String failReason;

        /** 创建关系值解析结果。 */
        private ValueResult(Set<Object> values, String failReason) {
            this.values = values;
            this.failReason = failReason;
        }

        /** 创建成功结果。 */
        private static ValueResult success(Set<Object> values) { return new ValueResult(values, null); }
        /** 创建失败结果。 */
        private static ValueResult failure(String reason) {
            return new ValueResult(Collections.emptySet(), reason);
        }
        /** 判断关系值解析是否失败。 */
        private boolean hasFailure() { return StringUtils.hasText(failReason); }
    }

    /** 单个关系栈步骤执行结果。 */
    private static final class RelationStepResult {
        private final SyncResult failure;

        /** 创建步骤结果。 */
        private RelationStepResult(SyncResult failure) { this.failure = failure; }
        /** 创建成功步骤结果。 */
        private static RelationStepResult success() { return new RelationStepResult(null); }
        /** 创建失败步骤结果。 */
        private static RelationStepResult failure(SyncResult failure) {
            return new RelationStepResult(failure);
        }
        /** 判断步骤是否失败。 */
        private boolean hasFailure() { return failure != null; }
    }

    /** 递归记录筛选器。 */
    private interface RecordSelector {
        /** 返回记录是否尚未访问。 */
        boolean select(TransferRecord record);
    }

    /** 单个对象同步结果及后续关系所需记录。 */
    private static final class ObjectExecutionResult {
        private final SyncResult syncResult;
        private final List<? extends TransferRecord> records;
        private final boolean executed;

        /** 创建对象执行结果。 */
        private ObjectExecutionResult(SyncResult syncResult,
                List<? extends TransferRecord> records, boolean executed) {
            this.syncResult = syncResult;
            this.records = CollectionUtils.isEmpty(records)
                    ? Collections.<TransferRecord>emptyList()
                    : Collections.unmodifiableList(new ArrayList<TransferRecord>(records));
            this.executed = executed;
        }

        /** 创建对象执行成功结果。 */
        private static ObjectExecutionResult success(String objectType,
                List<? extends TransferRecord> records) {
            return new ObjectExecutionResult(SyncResult.success(objectType), records, true);
        }

        /** 创建递归对象全部重复时的跳过结果。 */
        private static ObjectExecutionResult skipped(String objectType) {
            return new ObjectExecutionResult(SyncResult.success(objectType),
                    Collections.<TransferRecord>emptyList(), false);
        }

        /** 创建对象执行失败结果。 */
        private static ObjectExecutionResult failure(String objectType, String failReason) {
            return new ObjectExecutionResult(SyncResult.failure(objectType, failReason),
                    Collections.<TransferRecord>emptyList(), false);
        }

        /** 获取同步结果。 */
        private SyncResult getSyncResult() { return syncResult; }
        /** 获取后续关系所需记录。 */
        private List<? extends TransferRecord> getRecords() { return records; }
        /** 判断对象是否真实执行。 */
        private boolean isExecuted() { return executed; }
    }

    private TransferInstance<?> resolveTransferInstance(BatchControl batch) {
        return StringUtils.hasText(batch.getModule()) && transferInstanceRegistry != null
                ? transferInstanceRegistry.find(batch.getModule()) : null;
    }

    private String validateRootObject(BatchControl batch, TransferInstance<?> transferInstance) {
        String expectedObjectType = resolveRootObjectType(transferInstance);
        if (!StringUtils.hasText(batch.getRootObjectType())) {
            return "批次根对象类型不能为空";
        }
        if (!Objects.equals(expectedObjectType, batch.getRootObjectType())) {
            return "批次根对象类型与转储定义不一致，expected=" + expectedObjectType
                    + ", actual=" + batch.getRootObjectType();
        }
        return null;
    }

    private String resolveRootObjectType(TransferInstance<?> transferInstance) {
        TransferObjectDefinition<?> definition = transferInstance == null ? null : transferInstance.rootDefinition();
        return definition == null ? null : definition.getObjectType();
    }

    /**
     * 在独立同步事务内执行同步阶段。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     */
    private void runSyncStage(final BatchControl batch, final String workerId,
            final Timestamp claimTime) {
        try {
            transactionExecutor.execute(new Supplier<Void>() {
                /**
                 * 执行事务内同步阶段。
                 *
                 * @return 空结果
                 */
                @Override
                public Void get() {
                    executeSyncInTransaction(batch, workerId, claimTime);
                    return null;
                }
            });
        } catch (RuntimeException e) {
            markFailed(batch, workerId, claimTime, BatchStatus.RUNNING,
                    FailStage.SYNC, failureMessage(e));
            throw e;
        }
    }

    /**
     * 执行 Verify 状态桥接。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     */
    private void runVerifyStage(BatchControl batch, String workerId, Timestamp claimTime) {
        if (Objects.isNull(verifier)) {
            throw new IllegalStateException("默认空Verify不能为空");
        }
        VerifyResult verifyResult;
        try {
            verifyResult = verifier.verify(batch.getId());
        } catch (RuntimeException e) {
            markFailed(batch, workerId, claimTime, BatchStatus.SYNC_DONE,
                    FailStage.VERIFY, failureMessage(e));
            throw e;
        }
        if (verifyResult.hasFailure()) {
            String failReason = verifyResult.getFailReason();
            markFailed(batch, workerId, claimTime, BatchStatus.SYNC_DONE, FailStage.VERIFY,
                    failReason);
            throw new IllegalStateException(failReason);
        }
        BatchExecutionResult statusResult = updateStatus(batch, workerId, claimTime,
                BatchStatus.SYNC_DONE, BatchStatus.VERIFY_DONE);
        if (statusResult.hasFailure()) {
            markFailed(batch, workerId, claimTime, BatchStatus.SYNC_DONE, FailStage.STATUS_UPDATE,
                    statusResult.getFailReason());
            throwStatusFailure(statusResult);
        }
    }

    /** 将存在 Inline 对象的批次从 VERIFY_DONE 推进到 CLEANING。 */
    private void runInlineCleanStage(BatchControl batch, String workerId, Timestamp claimTime) {
        BatchExecutionResult cleaningResult = updateStatus(batch, workerId, claimTime,
                BatchStatus.VERIFY_DONE, BatchStatus.CLEANING);
        if (cleaningResult.hasFailure()) {
            markFailed(batch, workerId, claimTime, BatchStatus.VERIFY_DONE, FailStage.STATUS_UPDATE,
                    cleaningResult.getFailReason());
            throwStatusFailure(cleaningResult);
        }
    }

    /** 在 CLEANING owner 下同步完成 Inline，并为 Scheduled 清理保留当前断点。 */
    private void runCleaningStage(BatchControl batch, String workerId, Timestamp claimTime,
            BatchExecutionAttempt attempt) {
        ObjectCleanResult inlineCleanResult = cleanInlineItems(batch.getId(), workerId, claimTime);
        if (inlineCleanResult.hasFailure()) {
            markFailed(batch, workerId, claimTime, BatchStatus.CLEANING,
                    FailStage.INLINE_CLEAN, inlineCleanResult.getFailReason());
            throw new IllegalStateException(inlineCleanResult.getFailReason());
        }
        if (hasPendingScheduledClean(batch.getId())) {
            // 混合模式保持 CLEANING 和当前 owner，由 TaskEngine 按原 owner CAS 接管剩余 Scheduled Item。
            return;
        }
        updateAttemptPhase(attempt, BatchStatus.CLEANING, FailStage.STATUS_UPDATE);
        BatchExecutionResult cleanDoneResult = updateStatus(batch, workerId, claimTime,
                BatchStatus.CLEANING, BatchStatus.CLEAN_DONE);
        if (cleanDoneResult.hasFailure()) {
            markFailed(batch, workerId, claimTime, BatchStatus.CLEANING, FailStage.STATUS_UPDATE,
                    cleanDoneResult.getFailReason());
            throwStatusFailure(cleanDoneResult);
        }
    }

    /**
     * 将无 Scheduled 对象的批次从 VERIFY_DONE 推进到 CLEAN_DONE。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     */
    private void runCleanDoneStage(BatchControl batch, String workerId, Timestamp claimTime) {
        BatchExecutionResult cleanDoneResult = updateStatus(batch, workerId, claimTime,
                BatchStatus.VERIFY_DONE, BatchStatus.CLEAN_DONE);
        if (cleanDoneResult.hasFailure()) {
            markFailed(batch, workerId, claimTime, BatchStatus.VERIFY_DONE,
                    FailStage.STATUS_UPDATE, cleanDoneResult.getFailReason());
            throwStatusFailure(cleanDoneResult);
        }
    }

    /**
     * 清理批次中的 Inline 对象，已完成对象在断点重试时直接跳过。
     *
     * @param batchId 批次 ID
     * @param workerId 当前批次 owner
     * @param claimTime 当前批次领取时间
     * @return 清理结果
     */
    private ObjectCleanResult cleanInlineItems(Long batchId, String workerId, Timestamp claimTime) {
        List<ItemControl> items = controlService.listItems(batchId);
        if (CollectionUtils.isEmpty(items)) {
            return ObjectCleanResult.cleaned(0);
        }
        if (hasPendingClean(items) && Objects.isNull(cleanModeResolver)) {
            return ObjectCleanResult.failed("存在待清理对象但CleanModeResolver未配置");
        }
        int cleanCount = 0;
        for (ItemControl item : items) {
            if (!shouldCleanInline(item)) {
                continue;
            }
            ObjectCleanResult cleanResult = cleanInlineItemSafely(item, workerId, claimTime);
            if (cleanResult.hasFailure()) {
                return cleanResult;
            }
            cleanCount += cleanResult.getCleanCount();
        }
        return ObjectCleanResult.cleaned(cleanCount);
    }

    /** 将清理器、事务管理器和账本回写抛出的异常统一转换为失败结果。 */
    private ObjectCleanResult cleanInlineItemSafely(ItemControl item, String workerId, Timestamp claimTime) {
        try {
            ObjectCleanResult result = cleanInlineItem(item, workerId, claimTime);
            if (result.hasFailure() && StringUtils.hasText(result.getFailReason())
                    && result.getFailReason().startsWith("清理分段执行异常：")) {
                // 保持 Inline 阶段既有错误口径，便于失败断点和运维日志继续按阶段识别。
                return ObjectCleanResult.failed(result.getFailReason()
                        .replaceFirst("清理分段执行异常：", "Inline清理执行异常："));
            }
            return result;
        } catch (RuntimeException e) {
            return ObjectCleanResult.failed("Inline清理执行异常：" + e.getClass().getSimpleName());
        }
    }

    /** 判断对象是否需要在当前批次线程执行清理。 */
    private boolean shouldCleanInline(ItemControl item) {
        return isPendingClean(item) && cleanModeResolver.isInline(item.getObjectType());
    }

    /** 使用统一分段事务执行单个 Inline 对象清理。 */
    private ObjectCleanResult cleanInlineItem(final ItemControl item, String workerId, Timestamp claimTime) {
        if (Objects.isNull(itemCleanExecutor)) {
            return ObjectCleanResult.failed("Inline清理组件未配置：objectType=" + item.getObjectType());
        }
        // Inline Clean 执行期间批次必须继续由当前 worker 持有并停留在 CLEANING。
        return itemCleanExecutor.clean(item, workerId, claimTime, BatchStatus.CLEANING);
    }

    /** 判断批次是否存在需要当前线程同步执行的 Inline 对象。 */
    private boolean hasPendingInlineClean(Long batchId) {
        List<ItemControl> items = controlService.listItems(batchId);
        if (CollectionUtils.isEmpty(items) || Objects.isNull(cleanModeResolver)) {
            return false;
        }
        for (ItemControl item : items) {
            if (isPendingClean(item) && cleanModeResolver.isInline(item.getObjectType())) {
                return true;
            }
        }
        return false;
    }

    /** 判断批次是否仍有需要由 TaskEngine 异步提交的 Scheduled 对象。 */
    private boolean hasPendingScheduledClean(Long batchId) {
        List<ItemControl> items = controlService.listItems(batchId);
        if (CollectionUtils.isEmpty(items)) {
            return false;
        }
        for (ItemControl item : items) {
            if (isPendingClean(item) && Objects.nonNull(cleanModeResolver)
                    && cleanModeResolver.isTableScheduled(item.getObjectType())) {
                return true;
            }
        }
        return false;
    }

    /** 判断批次是否存在尚未完成的清理对象。 */
    private boolean hasPendingClean(List<ItemControl> items) {
        for (ItemControl item : items) {
            if (isPendingClean(item)) {
                return true;
            }
        }
        return false;
    }

    /** NOT_CLEANED 与可恢复 FAILED 都属于待清理状态。 */
    private boolean isPendingClean(ItemControl item) {
        return Objects.nonNull(item)
                && (ItemCleanStatus.NOT_CLEANED.name().equals(item.getCleanStatus())
                || ItemCleanStatus.FAILED.name().equals(item.getCleanStatus()));
    }

    /**
     * 执行 CLEAN_DONE 到 DONE 的最终状态推进。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     */
    private void runDoneStage(BatchControl batch, String workerId, Timestamp claimTime) {
        BatchExecutionResult doneResult = updateStatus(batch, workerId, claimTime,
                BatchStatus.CLEAN_DONE, BatchStatus.DONE);
        if (doneResult.hasFailure()) {
            markFailed(batch, workerId, claimTime, BatchStatus.CLEAN_DONE, FailStage.STATUS_UPDATE,
                    doneResult.getFailReason());
            throwStatusFailure(doneResult);
        }
    }

    /**
     * 按 ownership 标记批次失败。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param fromStatus 原状态
     * @param failStage 失败阶段
     * @param failReason 失败原因
     */
    private void markFailed(BatchControl batch, String workerId, Timestamp claimTime,
            BatchStatus fromStatus, FailStage failStage, String failReason) {
        controlService.updateBatchStatusByOwner(batch.getId(), workerId, claimTime, fromStatus,
                BatchStatus.FAILED, failStage, failReason);
    }

    /**
     * 校验 ownership 并返回当前批次快照。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @return 当前批次快照
     */
    private BatchControl verifyOwnershipForCurrentBatch(BatchControl batch, String workerId, Timestamp claimTime) {
        if (Objects.isNull(batch)) {
            throw new IllegalStateException("批次不能为空，拒绝执行");
        }
        BatchControl currentBatch = controlService.getBatch(batch.getId());
        if (Objects.isNull(currentBatch)) {
            throw new IllegalStateException("批次ownership当前记录不存在，拒绝执行");
        }
        if (!StringUtils.hasText(workerId) || Objects.isNull(claimTime) || !workerId.equals(currentBatch.getWorkerId())
                || !claimTime.equals(currentBatch.getClaimTime())) {
            throw new IllegalStateException("批次ownership已变化，拒绝执行");
        }
        if (BatchStatus.RUNNING.name().equals(currentBatch.getStatus())
                || BatchStatus.SYNC_DONE.name().equals(currentBatch.getStatus())
                || BatchStatus.VERIFY_DONE.name().equals(currentBatch.getStatus())
                || BatchStatus.CLEANING.name().equals(currentBatch.getStatus())
                || BatchStatus.CLEAN_DONE.name().equals(currentBatch.getStatus())) {
            return currentBatch;
        }
        throw new IllegalStateException("批次状态不允许执行：" + currentBatch.getStatus());
    }

    /**
     * 在 batch 同步事务内执行同步阶段。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     */
    private void executeSyncInTransaction(BatchControl batch, String workerId, Timestamp claimTime) {
        BatchExecutionResult ownershipResult = verifyOwnership(batch, workerId, claimTime);
        if (ownershipResult.hasFailure()) {
            throwStatusFailure(ownershipResult);
        }
        SyncResult syncResult = transfer(batch);
        if (syncResult.hasFailure()) {
            throw new IllegalStateException(syncResult.getFailReason());
        }
        BatchExecutionResult statusResult = updateStatus(batch, workerId, claimTime,
                BatchStatus.RUNNING, BatchStatus.SYNC_DONE);
        if (statusResult.hasFailure()) {
            throwStatusFailure(statusResult);
        }
    }

    private String failureMessage(RuntimeException failure) {
        return StringUtils.hasText(failure.getMessage())
                ? failure.getMessage() : failure.getClass().getSimpleName();
    }

    /**
     * 执行前校验批次 ownership。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @return 批次执行结果
     */
    private BatchExecutionResult verifyOwnership(BatchControl batch, String workerId, Timestamp claimTime) {
        if (Objects.isNull(batch) || !BatchStatus.RUNNING.name().equals(batch.getStatus())) {
            return BatchExecutionResult.failure(resolveTaskId(batch), resolveBatchId(batch),
                    FailStage.STATUS_UPDATE, "批次不是RUNNING状态，拒绝同步");
        }
        if (!StringUtils.hasText(workerId) || Objects.isNull(claimTime) || !workerId.equals(batch.getWorkerId())
                || !claimTime.equals(batch.getClaimTime())) {
            return BatchExecutionResult.failure(batch.getTaskId(), batch.getId(),
                    FailStage.STATUS_UPDATE, "批次ownership不匹配，拒绝执行");
        }
        BatchControl currentBatch = controlService.getBatch(batch.getId());
        if (Objects.isNull(currentBatch)) {
            return BatchExecutionResult.failure(batch.getTaskId(), batch.getId(),
                    FailStage.STATUS_UPDATE, "批次ownership当前记录不存在，拒绝执行");
        }
        if (!BatchStatus.RUNNING.name().equals(currentBatch.getStatus())
                || !workerId.equals(currentBatch.getWorkerId()) || !claimTime.equals(currentBatch.getClaimTime())) {
            return BatchExecutionResult.failure(batch.getTaskId(), batch.getId(),
                    FailStage.STATUS_UPDATE, "批次ownership已变化，拒绝执行");
        }
        return BatchExecutionResult.success(batch.getTaskId(), batch.getId(), BatchStatus.RUNNING);
    }

    /**
     * 按 ownership 条件推进批次状态。
     *
     * @param batch 批次控制记录
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @return 批次执行结果
     */
    private BatchExecutionResult updateStatus(BatchControl batch, String workerId, Timestamp claimTime,
            BatchStatus fromStatus, BatchStatus toStatus) {
        boolean updated = controlService.updateBatchStatusByOwner(batch.getId(), workerId, claimTime, fromStatus, toStatus,
                null, null);
        if (!updated) {
            return BatchExecutionResult.failure(batch.getTaskId(), batch.getId(), FailStage.STATUS_UPDATE,
                    StatusUpdateFailure.encode(toStatus, "批次状态推进失败"));
        }
        return BatchExecutionResult.success(batch.getTaskId(), batch.getId(), toStatus);
    }

    /**
     * 抛出状态失败异常。
     *
     * @param statusResult 状态失败结果
     */
    private void throwStatusFailure(BatchExecutionResult statusResult) {
        throw new IllegalStateException(statusResult.getFailReason());
    }

    /**
     * 解析任务 ID。
     *
     * @param batch 批次控制记录
     * @return 任务 ID
     */
    private Long resolveTaskId(BatchControl batch) { return Objects.isNull(batch) ? null : batch.getTaskId(); }

    /**
     * 解析批次 ID。
     *
     * @param batch 批次控制记录
     * @return 批次 ID
     */
    private Long resolveBatchId(BatchControl batch) { return Objects.isNull(batch) ? null : batch.getId(); }

    /**
     * 批次执行阶段结果。
     */
    private static class BatchExecutionResult {
        /** 任务 ID。 */
        private Long taskId;
        /** 批次 ID。 */
        private Long batchId;
        /** 批次状态。 */
        private BatchStatus batchStatus;
        /** 失败阶段。 */
        private FailStage failStage;
        /** 失败原因。 */
        private String failReason;

        /**
         * 创建成功结果。
         *
         * @param taskId 任务 ID
         * @param batchId 批次 ID
         * @param batchStatus 批次状态
         * @return 批次执行结果
         */
        private static BatchExecutionResult success(Long taskId, Long batchId, BatchStatus batchStatus) {
            BatchExecutionResult result = new BatchExecutionResult();
            result.taskId = taskId;
            result.batchId = batchId;
            result.batchStatus = batchStatus;
            return result;
        }

        /**
         * 创建失败结果。
         *
         * @param taskId 任务 ID
         * @param batchId 批次 ID
         * @param failStage 失败阶段
         * @param failReason 失败原因
         * @return 批次执行结果
         */
        private static BatchExecutionResult failure(Long taskId, Long batchId, FailStage failStage,
                String failReason) {
            BatchExecutionResult result = new BatchExecutionResult();
            result.taskId = taskId;
            result.batchId = batchId;
            result.failStage = failStage;
            result.failReason = failReason;
            return result;
        }

        /**
         * 判断是否失败。
         *
         * @return true 表示失败
         */
        private boolean hasFailure() {
            return Objects.nonNull(failStage);
        }

        /**
         * 获取失败原因。
         *
         * @return 失败原因
         */
        private String getFailReason() { return failReason; }
    }
}
