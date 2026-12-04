package io.kkcoca.transfer.task;

import io.kkcoca.transfer.TransferRequest;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.stage.clean.CleanSubmitResult;
import io.kkcoca.transfer.stage.clean.CleanSubmitStatus;
import io.kkcoca.transfer.stage.clean.ItemCleanCommand;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import io.kkcoca.transfer.stage.produce.ProduceStage;
import io.kkcoca.transfer.task.dto.ProduceResult;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 数据转储任务执行引擎。
 * <p>
 * 引擎负责批次执行主链路：任务创建、决定何时获取批次、并行执行和状态汇总。
 * BatchClaimService 保证 Batch 能否领取以及恢复状态的原子正确性。
 * 窗口状态机和调度决策由 TaskWindowScheduler 负责，引擎只响应调度命令（startDispatch/stopDispatch）。
 * 不再维护窗口状态，通过注入的调度控制接口由外部控制批次领取时机。
 *
 * @author by AI.Coding
 * @date 2026-05-14
 */
public class TaskEngine implements io.kkcoca.transfer.TransferEngine {

    /** 日志记录器。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(TaskEngine.class);
    /** 默认最大重试次数。 */
    private static final int DEFAULT_MAX_RETRY_COUNT = 3;
    /** 默认 RUNNING 超时时间，分钟。 */
    private static final int DEFAULT_RUNNING_TIMEOUT_MINUTES = 60;
    /** 默认调度空闲等待毫秒数。 */
    private static final long DEFAULT_DISPATCH_IDLE_WAIT_MILLIS = 1000L;
    /** 默认可执行任务查询数量。 */
    private static final int DEFAULT_EXECUTABLE_TASK_LIMIT = 10;
    /** 默认单任务单轮最大推进轮数。 */
    private static final int DEFAULT_MAX_DISPATCH_ROUNDS_PER_TASK = Integer.MAX_VALUE;
    /** 默认单轮 Scheduled Clean 候选批次数。 */
    private static final int DEFAULT_CLEAN_BATCH_LIMIT = 32;
    /** 默认 CLEANING 超时分钟数。 */
    private static final int DEFAULT_CLEANING_TIMEOUT_MINUTES = 60;
    /** 任务批次数 CAS 冲突后的最大重算次数。 */
    private static final int MAX_TASK_SUMMARY_RECONCILE_ATTEMPTS = 3;
    /** Task 生产阶段。 */
    private ProduceStage produceStage;
    /** 批次领取服务。 */
    private BatchClaimService batchClaimService;
    /** 单批次执行器。 */
    private BatchExecutor batchExecutor;
    /** Item Scheduled Clean 异步执行器。 */
    private ItemCleanExecutor itemCleanExecutor;
    /** 对象清理模式解析器。 */
    private CleanModeResolver cleanModeResolver;
    /** 控制账本服务。 */
    private ControlService controlService;
    /** 最大重试次数。 */
    private Integer maxRetryCount = DEFAULT_MAX_RETRY_COUNT;
    /** RUNNING 超时时间，分钟。 */
    private Integer runningTimeoutMinutes = DEFAULT_RUNNING_TIMEOUT_MINUTES;
    /** 调度运行标记。 */
    private final AtomicBoolean dispatchRunning = new AtomicBoolean(false);
    /** 当前 TaskEngine 实例的 Scheduled Clean owner 前缀，用于区分其他节点持有的 CLEANING。 */
    private final String cleanWorkerPrefix = "clean_" + Long.toString(System.nanoTime()) + "_";
    /** 当前Sync阶段是否已经发送收尾通知。 */
    private final AtomicBoolean syncTailPhaseNotified = new AtomicBoolean(false);
    /** Sync进入Clean收尾阶段的监听器。 */
    private Runnable syncTailPhaseListener;
    /** 调度线程池，引擎内部属性。 */
    private final ExecutorService dispatchExecutor = Executors.newSingleThreadExecutor();
    /** 当前调度循环 Future，用于关闭时等待领取动作停止。 */
    private volatile Future<?> dispatchFuture;
    /** 调度空闲等待毫秒数。 */
    private long dispatchIdleWaitMillis = DEFAULT_DISPATCH_IDLE_WAIT_MILLIS;
    /** 可执行任务查询数量。 */
    private int executableTaskLimit = DEFAULT_EXECUTABLE_TASK_LIMIT;
    /** 单任务单轮最大推进轮数。 */
    private int maxDispatchRoundsPerTask = DEFAULT_MAX_DISPATCH_ROUNDS_PER_TASK;
    /** 单轮 Scheduled Clean 候选批次数。 */
    private int cleanBatchLimit = DEFAULT_CLEAN_BATCH_LIMIT;
    /** CLEANING 超时分钟数。 */
    private Integer cleaningTimeoutMinutes = DEFAULT_CLEANING_TIMEOUT_MINUTES;
    /** 调度完成回调，由调度器设置，dispatchLoop 检测到无待执行任务且无活跃批次时触发。 */
    private volatile Runnable dispatchCompletionHandler;
    /** 标记调度完成回调是否已触发，避免重复调用。 */
    private volatile boolean completionSignalled;

    /** 设置 Task 生产阶段。 */
    public void setProduceStage(ProduceStage produceStage) { this.produceStage = produceStage; }
    /** 设置批次领取服务。 */
    public void setBatchClaimService(BatchClaimService batchClaimService) {
        this.batchClaimService = batchClaimService;
    }
    /** 设置单批次执行器。 */
    public void setBatchExecutor(BatchExecutor batchExecutor) { this.batchExecutor = batchExecutor; }
    /** 设置 Item Scheduled Clean 异步执行器。 */
    public void setItemCleanExecutor(ItemCleanExecutor itemCleanExecutor) {
        this.itemCleanExecutor = itemCleanExecutor;
    }
    /** 设置对象清理模式解析器。 */
    public void setCleanModeResolver(CleanModeResolver cleanModeResolver) {
        this.cleanModeResolver = cleanModeResolver;
    }
    /**
     * 设置Sync进入Clean收尾阶段的监听器。
     *
     * @param syncTailPhaseListener Sync收尾监听器
     */
    public void setSyncTailPhaseListener(Runnable syncTailPhaseListener) { this.syncTailPhaseListener = syncTailPhaseListener; }
    /** 设置控制账本服务。 */
    public void setControlService(ControlService controlService) { this.controlService = controlService; }
    /** 设置最大重试次数。 */
    public void setMaxRetryCount(Integer maxRetryCount) { this.maxRetryCount = maxRetryCount; }
    /** 设置 RUNNING 超时时间。 */
    public void setRunningTimeoutMinutes(Integer runningTimeoutMinutes) { this.runningTimeoutMinutes = runningTimeoutMinutes; }
    /** 设置调度空闲等待毫秒数。 */
    public void setDispatchIdleWaitMillis(long dispatchIdleWaitMillis) { this.dispatchIdleWaitMillis = dispatchIdleWaitMillis; }
    /** 设置可执行任务查询数量。 */
    public void setExecutableTaskLimit(int executableTaskLimit) { this.executableTaskLimit = executableTaskLimit; }
    /** 设置单任务单轮最大推进轮数。 */
    public void setMaxDispatchRoundsPerTask(int maxDispatchRoundsPerTask) { this.maxDispatchRoundsPerTask = maxDispatchRoundsPerTask; }
    /** 设置单轮 Scheduled Clean 候选批次数。 */
    public void setCleanBatchLimit(int cleanBatchLimit) { this.cleanBatchLimit = cleanBatchLimit; }
    /** 设置 CLEANING 超时时间。 */
    public void setCleaningTimeoutMinutes(Integer cleaningTimeoutMinutes) {
        this.cleaningTimeoutMinutes = cleaningTimeoutMinutes;
    }

    /**
     * 关闭任务引擎内部调度线程。
     * <p>
     * BatchExecutor 由 Spring Bean 单独托管销毁，这里只释放 TaskEngine 自建的调度线程。
     */
    public void shutdown() {
        // 容器关闭时先停止调度循环，避免线程池关闭后仍尝试提交新任务。
        dispatchRunning.set(false);
        dispatchExecutor.shutdown();
    }

    /**
     * 启动批次调度。
     * <p>
     * 引擎响应调度命令，启动后台批次调度线程。
     * 窗口状态和调度决策由 TaskWindowScheduler 负责。
     */
    public void startDispatch() { startDispatch(null); }

    /**
     * 启动批次调度并注册调度完成回调。
     * <p>
     * 当 dispatchLoop 检测到无待执行任务且无活跃批次时，事件驱动调用回调，
     * 替代原先5秒轮询，使立即执行与定时窗口执行路径统一。
     *
     * @param completionHandler 调度完成回调，为 null 时不触发
     */
    public void startDispatch(Runnable completionHandler) {
        if (!dispatchRunning.compareAndSet(false, true)) {
            return;
        }
        // 每次启动先按保守的 Sync 阶段运行，待控制账本确认无可执行 Sync 任务后再进入 Clean 收尾。
        this.dispatchCompletionHandler = completionHandler;
        this.completionSignalled = false;
        enterSyncCleanPhase();
        dispatchFuture = dispatchExecutor.submit(new Runnable() {
            @Override
            public void run() { dispatchLoop(); }
        });
    }

    /**
     * 停止批次调度。
     * <p>
     * 引擎响应调度命令，停止后台批次调度线程。
     */
    public void stopDispatch() {
        dispatchRunning.set(false);
    }

    /**
     * 有界等待当前调度循环退出，确保停止命令后不再发生新的批次领取。
     *
     * @param timeout 等待时长
     * @param unit 时间单位
     * @return true 表示调度循环已经退出
     */
    public boolean awaitDispatchStopped(long timeout, TimeUnit unit) {
        Future<?> currentFuture = dispatchFuture;
        if (Objects.isNull(currentFuture)) {
            return true;
        }
        try {
            currentFuture.get(timeout, unit);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("等待数据转储调度循环退出时线程被中断", e);
            return false;
        } catch (ExecutionException e) {
            // 调度循环已经结束，异常由循环自身日志和控制账本记录，关闭流程可继续。
            LOGGER.warn("数据转储调度循环异常结束", e);
            return true;
        } catch (TimeoutException e) {
            LOGGER.warn("等待数据转储调度循环退出超时，timeout={} {}", timeout, unit);
            return false;
        }
    }

    /**
     * 判断批次调度是否运行。
     *
     * @return 是否运行
     */
    public boolean isDispatchRunning() { return dispatchRunning.get(); }

    /** 非阻塞检查调度线程是否真正退出，供切库收敛等待使用。 */
    boolean isDispatchStopped() {
        Future<?> current = dispatchFuture;
        return current == null || current.isDone();
    }

    /**
     * 判断是否有活跃的批次。
     * <p>
     * 供 TaskWindowScheduler 的 DRAINING 状态判断使用。
     *
     * @return 是否有活跃批次
     */
    public boolean hasActiveBatches() {
        if (Objects.isNull(controlService)) {
            return Objects.nonNull(batchExecutor) && batchExecutor.hasActiveWork();
        }
        // BatchExecutor 只有 Callable 真实退出才释放尝试，Future cancel 不代表物理空闲。
        return (Objects.nonNull(batchExecutor) && batchExecutor.hasActiveWork()) || controlService.hasActiveBatches()
                || (Objects.nonNull(itemCleanExecutor) && itemCleanExecutor.hasActiveWork());
    }

    /**
     * 判断是否存在可继续调度的任务。
     * <p>
     * 供窗口恢复判断使用，覆盖 READY 任务、可重试 FAILED 批次和超时 RUNNING 批次。
     *
     * @return true 表示存在可调度任务
     */
    public boolean hasDispatchableTasks() {
        if (Objects.isNull(controlService)) {
            return false;
        }
        // 窗口恢复关注是否需要重新启动调度，不复用刷新保护的活跃批次查询。
        return !CollectionUtils.isEmpty(controlService.listExecutableTasks(getRunningTimeoutBefore(),
                resolveMaxRetryCount(), 1));
    }

    /**
     * 判断窗口启动或服务重启后是否存在需要恢复的工作。
     * <p>
     * 除 READY、可重试失败和超时断点外，还必须包含尚未收敛的活跃中间态。
     * 独立 Clean 开启后，VERIFY_DONE/CLEANING 可能是旧任务唯一剩余工作，不能因此创建重复 Task。
     *
     * @return true 表示应恢复现有 TaskEngine 调度，而不是创建新任务
     */
    public boolean hasWindowRecoveryWork() {
        return hasDispatchableTasks() || hasActiveBatches();
    }

    /**
     * DRAINING 阶段继续推进独立 Clean，但不再查询或领取新的 Sync 批次。
     * <p>
     * 窗口关闭只限制新的主链路写入；已进入 VERIFY_DONE 的批次仍需持续从数据库补领，
     * 否则超过单轮提交容量的 backlog 会让窗口永久停留在 DRAINING。
     *
     * @return true 表示本轮 Clean 调度调用完成
     */
    public boolean continueCleanDuringDraining() {
        // 数据库 RUNNING 已被超时 fencing 后，旧 callable 仍可能继续写；物理退出前禁止尾段通知和 Restore。
        if ((Objects.nonNull(batchExecutor) && batchExecutor.hasActiveWork())
                || (Objects.nonNull(controlService) && controlService.hasRunningSyncBatches())) {
            enterSyncCleanPhase();
        } else {
            enterTailCleanPhase();
        }
        dispatchCleanOnce();
        summarizeCompletedCleanTasks();
        return true;
    }

    /**
     * 执行调度循环。
     * <p>
     * 引擎持续调度批次，直到被外部调用 stopDispatch() 停止。
     * 批次领取的时机控制由 TaskWindowScheduler 负责，引擎只负责批次执行主链路。
     * <p>
     * 当单轮调度无工作可做且控制账本确认无待执行任务、无活跃批次时，
     * 事件驱动触发调度完成回调，替代原先5秒轮询，使立即执行与定时窗口执行路径统一。
     */
    private void dispatchLoop() {
        while (dispatchRunning.get()) {
            try {
                if (!dispatchOnce()) {
                    // 事件驱动检测调度完成：无活跃批次时才查待执行任务，避免批次运行期间多余DB查询。
                    if (!completionSignalled && !hasActiveBatches() && !hasDispatchableTasks()) {
                        completionSignalled = true;
                        if (dispatchCompletionHandler != null) {
                            dispatchCompletionHandler.run();
                        }
                        continue;
                    }
                    waitBeforeNextDispatch();
                }
            } catch (RuntimeException e) {
                LOGGER.warn("数据转储批次调度循环异常", e);
                waitBeforeNextDispatch();
            }
        }
    }

    /**
     * 执行单轮调度。
     *
     * @return 是否调度到任务或 Clean 工作
     */
    private boolean dispatchOnce() {
        boolean dispatched = dispatchTaskOnce();
        dispatched = dispatchCleanOnce() || dispatched;
        summarizeCompletedCleanTasks();
        return dispatched;
    }

    /**
     * 执行单轮 Sync/Verify 批次调度。
     *
     * @return 是否调度到任务
     */
    private boolean dispatchTaskOnce() {
        if (Objects.nonNull(batchExecutor) && batchExecutor.hasActiveWork()) {
            // 超时后仍未物理退出的旧批次执行不得与新领取重叠，避免同一批次重复写入。
            enterSyncCleanPhase();
            return false;
        }
        List<TaskControl> tasks = controlService.listExecutableTasks(getRunningTimeoutBefore(),
                resolveMaxRetryCount(), resolveExecutableTaskLimit());
        if (CollectionUtils.isEmpty(tasks)) {
            // 无可领取任务不代表最后一波写入已结束，RUNNING writer 必须继续阻止 Restore 和收尾并行度。
            if (controlService.hasRunningSyncBatches()) {
                enterSyncCleanPhase();
                return false;
            }
            // 没有可执行任务且不存在 RUNNING Sync 批次时才允许进入收尾阶段。
            enterTailCleanPhase();
            return false;
        }
        for (TaskControl task : tasks) {
            if (!dispatchRunning.get()) {
                return true;
            }
            TaskExecuteResult result = dispatchTaskBatches(task.getId(), resolveMaxDispatchRoundsPerTask(), true,
                    new Runnable() {
                        /** {@inheritDoc} */
                        @Override
                        public void run() { dispatchCleanDuringSync(); }
                    });
            if (result.hasFailure()) {
                LOGGER.info("数据转储任务本轮暂不可推进，taskId={},failReason={}", task.getId(), result.getFailReason());
            }
        }
        return true;
    }

    /**
     * 执行单轮 Clean 调度。
     *
     * @return 是否调度到 Clean 工作
     */
    public boolean dispatchCleanOnce() {
        if (Objects.isNull(controlService) || Objects.isNull(batchClaimService)
                || Objects.isNull(itemCleanExecutor) || Objects.isNull(cleanModeResolver)) {
            return false;
        }
        boolean dispatched = recoverTimedOutCleanBatches();
        List<Long> taskIds = controlService.listCleanableTaskIds(resolveMaxRetryCount(), resolveCleanBatchLimit());
        if (CollectionUtils.isEmpty(taskIds)) {
            return dispatched;
        }
        for (Long taskId : taskIds) {
            if (Objects.isNull(taskId)) {
                continue;
            }
            List<BatchControl> candidates = controlService.listCleanableBatches(taskId,
                    resolveMaxRetryCount(), resolveCleanBatchLimit());
            if (CollectionUtils.isEmpty(candidates)) {
                continue;
            }
            for (BatchControl candidate : candidates) {
                if (Objects.isNull(candidate) || !isScheduledCleanCandidate(candidate)) {
                    continue;
                }
                if (isForeignCleanOwner(candidate)) {
                    // 其他节点持有的 CLEANING 只能走超时恢复，普通轮次不得直接替换 owner。
                    continue;
                }
                if (BatchStatus.CLEANING.name().equals(candidate.getStatus())
                        && itemCleanExecutor.hasActiveItems(candidate.getId(), candidate.getWorkerId(),
                        candidate.getClaimTime())) {
                    continue;
                }
                BatchControl claimed = isCleanOwner(candidate) ? candidate
                        : batchClaimService.claimScheduledCleanBatch(candidate, generateCleanWorkerId(taskId));
                if (Objects.isNull(claimed)) {
                    continue;
                }
                dispatched = submitScheduledItems(claimed) || dispatched;
                aggregateScheduledCleanBatch(claimed);
            }
            // 不依赖进程内完成事件，每个受影响 Task 都按全部 Batch 当前终态执行绝对对账。
            TaskExecuteResult summaryResult = summarizeTask(taskId, "clean-reconcile");
            if (summaryResult.hasFailure()) {
                LOGGER.warn("Scheduled Clean 后任务绝对对账失败，taskId={},failReason={}", taskId,
                        summaryResult.getFailReason());
            }
            // Scheduled Clean 轮次后输出 Task 进度日志（仅在任务仍为 RUNNING 时），日志异常不影响执行流程。
            if (!summaryResult.hasFailure() && TaskStatus.RUNNING.equals(summaryResult.getTaskStatus())) {
                try {
                    TaskControl progressTask = controlService.getTask(taskId);
                    TransferProgress progressSnapshot = TransferProgress.of(controlService, progressTask);
                    TransferProgressLogger.logTaskProgress(taskId, progressSnapshot);
                } catch (RuntimeException e) {
                    LOGGER.debug("转储Scheduled Clean任务进度日志输出异常，taskId={}", taskId, e);
                }
            }
        }
        return dispatched;
    }

    /** 判断 CLEANING 批次是否已经由 Scheduled Clean owner 持有。 */
    private boolean isCleanOwner(BatchControl batch) {
        return BatchStatus.CLEANING.name().equals(batch.getStatus())
                && StringUtils.hasText(batch.getWorkerId()) && batch.getWorkerId().startsWith(cleanWorkerPrefix);
    }

    /** 判断 CLEANING 是否由其他 TaskEngine 实例的 Scheduled Clean owner 持有。 */
    private boolean isForeignCleanOwner(BatchControl batch) {
        return BatchStatus.CLEANING.name().equals(batch.getStatus())
                && StringUtils.hasText(batch.getWorkerId()) && batch.getWorkerId().startsWith("clean_")
                && !isCleanOwner(batch);
    }

    /** 恢复已超时且不存在当前 owner 物理 Item 的 CLEANING 批次。 */
    private boolean recoverTimedOutCleanBatches() {
        Timestamp timeoutBefore = getCleaningTimeoutBefore();
        List<BatchControl> timedOutBatches = controlService.listTimedOutCleaningBatches(timeoutBefore,
                resolveCleanBatchLimit());
        if (CollectionUtils.isEmpty(timedOutBatches)) {
            return false;
        }
        boolean recovered = false;
        for (BatchControl batch : timedOutBatches) {
            if (Objects.isNull(batch) || Objects.isNull(batch.getId())) {
                continue;
            }
            if (itemCleanExecutor.hasActiveItems(batch.getId(), batch.getWorkerId(), batch.getClaimTime())) {
                // Future 超时不等于 DELETE 线程退出，必须等待物理记录释放后才能 fencing 原 owner。
                continue;
            }
            recovered = batchClaimService.recoverTimedOutScheduledCleanBatch(batch, timeoutBefore) || recovered;
        }
        return recovered;
    }

    /** 判断候选批次不存在尚未完成的 Inline Item，避免错误账本进入 Scheduled Clean。 */
    private boolean isScheduledCleanCandidate(BatchControl batch) {
        List<ItemControl> items = controlService.listItems(batch.getId());
        if (CollectionUtils.isEmpty(items)) {
            return true;
        }
        for (ItemControl item : items) {
            if (Objects.nonNull(item) && cleanModeResolver.isInline(item.getObjectType())
                    && isPendingCleanItem(item)) {
                LOGGER.warn("数据转储批次仍有未完成Inline Item，跳过Scheduled Clean领取，batchId={},itemId={}",
                        batch.getId(), item.getId());
                return false;
            }
        }
        return true;
    }

    /** 逐项提交当前 owner 下仍可执行的 Scheduled Item。 */
    private boolean submitScheduledItems(BatchControl batch) {
        List<ItemControl> items = controlService.listItems(batch.getId());
        if (CollectionUtils.isEmpty(items)) {
            return false;
        }
        boolean submitted = false;
        for (ItemControl item : items) {
            if (!isScheduledCleanItem(item) || !isRetryableCleanItem(item)) {
                continue;
            }
            CleanSubmitResult result = itemCleanExecutor.trySubmit(new ItemCleanCommand(item,
                    batch.getWorkerId(), batch.getClaimTime(), BatchStatus.CLEANING));
            CleanSubmitStatus status = result.getStatus();
            if (CleanSubmitStatus.FULL.equals(status)) {
                // FULL 只表示本轮容量耗尽，保留 NOT_CLEANED 事实供下一轮继续。
                break;
            }
            if (CleanSubmitStatus.REJECTED.equals(status)) {
                markScheduledCleanBatchFailed(batch, "ItemCleanExecutor拒绝提交，itemId=" + item.getId());
                break;
            }
            submitted = true;
        }
        return submitted;
    }

    /** 根据 Scheduled Item 数据库状态和当前 owner 物理活跃状态绝对聚合 Batch。 */
    private void aggregateScheduledCleanBatch(BatchControl batch) {
        if (itemCleanExecutor.hasActiveItems(batch.getId(), batch.getWorkerId(), batch.getClaimTime())) {
            return;
        }
        List<ItemControl> items = controlService.listItems(batch.getId());
        boolean pending = false;
        boolean failed = false;
        if (!CollectionUtils.isEmpty(items)) {
            for (ItemControl item : items) {
                if (!isScheduledCleanItem(item)) {
                    continue;
                }
                if (ItemCleanStatus.FAILED.name().equals(item.getCleanStatus())) {
                    failed = true;
                } else if (!ItemCleanStatus.CLEANED.name().equals(item.getCleanStatus())
                        && !ItemCleanStatus.SKIPPED.name().equals(item.getCleanStatus())) {
                    pending = true;
                }
            }
        }
        if (pending) {
            return;
        }
        if (failed) {
            markScheduledCleanBatchFailed(batch, "存在清理失败对象明细，batchId=" + batch.getId());
            // Scheduled Clean 存在失败对象：输出 Clean 阶段失败和 Batch 汇总日志。
            logScheduledCleanStageFailed(batch, items, "存在清理失败对象明细");
            logScheduledBatchCompleted(batch);
            return;
        }
        boolean cleanDone = controlService.updateBatchStatusByOwner(batch.getId(), batch.getWorkerId(),
                batch.getClaimTime(), BatchStatus.CLEANING, BatchStatus.CLEAN_DONE, null, null);
        if (!cleanDone) {
            markScheduledCleanBatchFailed(batch, BatchStatus.CLEANING, FailStage.STATUS_UPDATE,
                    StatusUpdateFailure.encode(BatchStatus.CLEAN_DONE, "批次状态推进失败"));
            // Scheduled Clean 状态推进失败：输出 Clean 阶段失败和 Batch 汇总日志。
            logScheduledCleanStageFailed(batch, items, "批次状态推进失败");
            logScheduledBatchCompleted(batch);
            return;
        }
        // Scheduled Clean 完成：输出 Clean 阶段完成日志。
        TransferProgressLogger.logStageCompleted(batch.getTaskId(), batch.getId(),
                TransferProgressLogger.STAGE_CLEAN, "SUCCESS", items, 0L);
        boolean done = controlService.updateBatchStatusByOwner(batch.getId(), batch.getWorkerId(),
                batch.getClaimTime(), BatchStatus.CLEAN_DONE, BatchStatus.DONE, null, null);
        if (!done) {
            controlService.updateBatchStatusByOwner(batch.getId(), batch.getWorkerId(), batch.getClaimTime(),
                    BatchStatus.CLEAN_DONE, BatchStatus.FAILED, FailStage.STATUS_UPDATE,
                    StatusUpdateFailure.encode(BatchStatus.DONE, "批次状态推进失败"));
        }
        // Scheduled Clean 路径 Batch 最终汇总日志。
        logScheduledBatchCompleted(batch);
    }

    /** 输出 Scheduled Clean 阶段失败日志。 */
    private void logScheduledCleanStageFailed(BatchControl batch, List<ItemControl> items, String reason) {
        int failedCount = 0;
        if (!CollectionUtils.isEmpty(items)) {
            for (ItemControl item : items) {
                if (Objects.nonNull(item) && ItemCleanStatus.FAILED.name().equals(item.getCleanStatus())) {
                    failedCount++;
                }
            }
        }
        int retryCount = Objects.nonNull(batch.getRetryCount()) ? batch.getRetryCount() : 0;
        TransferProgressLogger.logStageFailed(batch.getTaskId(), batch.getId(),
                TransferProgressLogger.STAGE_CLEAN, failedCount, retryCount, reason);
    }

    /** 输出 Scheduled Clean 路径的 Batch 最终汇总日志。 */
    private void logScheduledBatchCompleted(BatchControl batch) {
        // 日志查询异常不得阻塞 Scheduled Clean 聚合流程。
        try {
            BatchControl latestBatch = controlService.getBatch(batch.getId());
            List<ItemControl> items = controlService.listItems(batch.getId());
            long elapsedMs = Objects.nonNull(latestBatch) && Objects.nonNull(latestBatch.getCreateTime())
                    ? System.currentTimeMillis() - latestBatch.getCreateTime().getTime() : 0L;
            TransferProgressLogger.logBatchCompleted(latestBatch, items, elapsedMs);
        } catch (RuntimeException e) {
            LOGGER.warn("转储Scheduled Clean批次汇总日志输出异常，batchId={}", batch.getId(), e);
        }
    }

    /** 按原 Scheduled Clean owner CAS 标记 Batch 失败，禁止提交拒绝被静默吞掉。 */
    private void markScheduledCleanBatchFailed(BatchControl batch, String failReason) {
        markScheduledCleanBatchFailed(batch, BatchStatus.CLEANING, FailStage.CLEAN, failReason);
    }

    /** 按指定来源状态和失败阶段执行 Scheduled Clean owner CAS 失败落账。 */
    private void markScheduledCleanBatchFailed(BatchControl batch, BatchStatus fromStatus,
            FailStage failStage, String failReason) {
        controlService.updateBatchStatusByOwner(batch.getId(), batch.getWorkerId(), batch.getClaimTime(),
                fromStatus, BatchStatus.FAILED, failStage, failReason);
    }

    /** 判断 Item 是否属于 TABLE_SCHEDULED 清理模式。 */
    private boolean isScheduledCleanItem(ItemControl item) {
        return Objects.nonNull(item) && cleanModeResolver.isTableScheduled(item.getObjectType());
    }

    /** 判断 Item 是否仍保留未完成清理事实。 */
    private boolean isPendingCleanItem(ItemControl item) {
        return Objects.nonNull(item) && (ItemCleanStatus.NOT_CLEANED.name().equals(item.getCleanStatus())
                || ItemCleanStatus.FAILED.name().equals(item.getCleanStatus()));
    }

    /** 判断 Scheduled Item 是否允许在当前 Batch 重试轮次继续提交。 */
    private boolean isRetryableCleanItem(ItemControl item) {
        if (ItemCleanStatus.NOT_CLEANED.name().equals(item.getCleanStatus())) {
            return true;
        }
        return ItemCleanStatus.FAILED.name().equals(item.getCleanStatus())
                && (Objects.isNull(item.getRetryCount()) || item.getRetryCount() < resolveMaxRetryCount());
    }

    /** 生成仅用于 Scheduled Clean owner fencing 的节点领取标识。 */
    private String generateCleanWorkerId(Long taskId) {
        return cleanWorkerPrefix + taskId + "_" + Long.toString(System.nanoTime());
    }

    /** 获取 CLEANING 超时边界。 */
    private Timestamp getCleaningTimeoutBefore() {
        int timeoutMinutes = Objects.isNull(cleaningTimeoutMinutes) || cleaningTimeoutMinutes <= 0
                ? DEFAULT_CLEANING_TIMEOUT_MINUTES : cleaningTimeoutMinutes;
        return new Timestamp(System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(timeoutMinutes));
    }

    /** 获取有效单轮 Scheduled Clean 候选批次数。 */
    private int resolveCleanBatchLimit() {
        return cleanBatchLimit <= 0 ? DEFAULT_CLEAN_BATCH_LIMIT : cleanBatchLimit;
    }

    /** 将 ItemCleanExecutor 切换到 Sync 阶段的正常并行度。 */
    private void enterSyncCleanPhase() {
        // Sync重新开始时允许后续真正进入尾段后再次发送一次通知。
        syncTailPhaseNotified.set(false);
        if (Objects.nonNull(itemCleanExecutor)) {
            itemCleanExecutor.enterSyncPhase();
        }
    }

    /**
     * 将 ItemCleanExecutor 切换到不存在可执行Sync任务后的收尾并行度，并发送一次尾段通知。
     */
    private void enterTailCleanPhase() {
        if (Objects.nonNull(itemCleanExecutor)) {
            itemCleanExecutor.enterTailPhase();
        }
        if (syncTailPhaseNotified.compareAndSet(false, true)) {
            notifySyncTailPhaseEntered();
        }
    }

    /** 通知窗口调度器Sync已进入Clean收尾阶段。 */
    private void notifySyncTailPhaseEntered() {
        if (Objects.nonNull(syncTailPhaseListener)) {
            syncTailPhaseListener.run();
        }
    }

    /**
     * 汇总 Clean 完成后受影响的任务。
     */
    public boolean summarizeCompletedCleanTasks() {
        if (Objects.isNull(controlService)) {
            return false;
        }
        boolean allSucceeded = true;
        // 关闭阶段只补齐仍有 Scheduled Clean 事实的任务，普通 READY Transfer Task 尚未运行，不应参与对账。
        List<Long> taskIds = controlService.listCleanableTaskIds(resolveMaxRetryCount(), resolveCleanBatchLimit());
        if (CollectionUtils.isEmpty(taskIds)) {
            return true;
        }
        for (Long taskId : taskIds) {
            if (Objects.isNull(taskId)) {
                continue;
            }
            try {
                TaskExecuteResult result = summarizeTask(taskId, "clean-reconcile");
                allSucceeded = !result.hasFailure() && allSucceeded;
            } catch (RuntimeException e) {
                allSucceeded = false;
                LOGGER.warn("数据转储Clean绝对对账异常，taskId={}", taskId, e);
            }
        }
        return allSucceeded;
    }

    /**
     * 等待下一轮调度。
     */
    private void waitBeforeNextDispatch() {
        try {
            Thread.sleep(resolveDispatchIdleWaitMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 获取有效调度空闲等待毫秒数。 */
    private long resolveDispatchIdleWaitMillis() {
        return dispatchIdleWaitMillis < 0L ? DEFAULT_DISPATCH_IDLE_WAIT_MILLIS : dispatchIdleWaitMillis;
    }

    /** 获取有效可执行任务查询数量。 */
    private int resolveExecutableTaskLimit() {
        return executableTaskLimit <= 0 ? DEFAULT_EXECUTABLE_TASK_LIMIT : executableTaskLimit;
    }

    /**
     * 获取 RUNNING 批次超时边界。
     *
     * @return RUNNING 超时边界
     */
    private Timestamp getRunningTimeoutBefore() {
        return new Timestamp(System.currentTimeMillis() - resolveRunningTimeoutMillis());
    }

    /**
     * 获取 RUNNING 批次超时毫秒数。
     *
     * @return RUNNING 超时毫秒数
     */
    private long resolveRunningTimeoutMillis() {
        int timeoutMinutes = Objects.isNull(runningTimeoutMinutes) ? DEFAULT_RUNNING_TIMEOUT_MINUTES : runningTimeoutMinutes;
        return TimeUnit.MINUTES.toMillis(timeoutMinutes);
    }

    /** 获取有效单任务单轮最大推进轮数。 */
    private int resolveMaxDispatchRoundsPerTask() {
        return maxDispatchRoundsPerTask <= 0 ? DEFAULT_MAX_DISPATCH_ROUNDS_PER_TASK : maxDispatchRoundsPerTask;
    }

    /**
     * 创建数据转储任务。
     *
     * @param request 转储任务请求
     * @return 任务执行结果
     */
    public TaskExecuteResult createTask(TransferRequest request) {
        // 生产阶段独立负责定义校验、账本创建和 INIT 状态收敛，TaskEngine 只转换结果。
        ProduceResult produceResult = produceStage.produce(request);
        if (produceResult.hasFailure()) {
            return TaskExecuteResult.failure(produceResult.getTaskId(), null, produceResult.getFailReason());
        }
        // 空范围任务直接 DONE，输出空范围 Task 完成日志。
        if (produceResult.getRootCount() == 0) {
            TransferProgressLogger.logTaskCompletedEmpty(produceResult.getTaskId());
        }
        return TaskExecuteResult.success(produceResult.getTaskId(), null, produceResult.getBatchCount(), 0, 0,
                produceResult.getRootCount() == 0 ? TaskStatus.DONE : TaskStatus.READY);
    }

//    /**
//     * 按任务聚合调度批次。
//     *
//     * @param taskId 任务 ID
//     * @return 任务执行结果
//     */
//    public TaskExecuteResult dispatchTaskBatches(Long taskId) {
//        return dispatchTaskBatches(taskId, Integer.MAX_VALUE, true);
//    }
//
//    /**
//     * 按任务聚合调度批次。
//     *
//     * @param taskId 任务 ID
//     * @param maxRounds 最大推进轮数
//     * @return 任务执行结果
//     */
//    private TaskExecuteResult dispatchTaskBatches(Long taskId, int maxRounds) {
//        return dispatchTaskBatches(taskId, maxRounds, true);
//    }

    /**
     * 调度并聚合任务批次。
     *
     * @param taskId 任务 ID
     * @param maxRounds 最大推进轮次
     * @param checkEngineState 是否检查引擎状态（RUNNING 时才允许领取新批次）
     * @return 任务执行结果
     */
    private TaskExecuteResult dispatchTaskBatches(Long taskId, int maxRounds, boolean checkEngineState) {
        return dispatchTaskBatches(taskId, maxRounds, checkEngineState, null);
    }

    /**
     * 调度并聚合任务批次，并在每轮Sync/Verify结束后触发后续阶段。
     *
     * @param taskId 任务 ID
     * @param maxRounds 最大推进轮次
     * @param checkEngineState 是否检查引擎状态（RUNNING 时才允许领取新批次）
     * @param roundCompletion 每轮Sync/Verify完成后的回调，可为空
     * @return 任务执行结果
     */
    private TaskExecuteResult dispatchTaskBatches(Long taskId, int maxRounds, boolean checkEngineState,
            Runnable roundCompletion) {
        TaskControl task = controlService.getTask(taskId);
        if (Objects.isNull(task)) {
            return TaskExecuteResult.failure(taskId, null, "任务控制记录不存在");
        }
        String workerId = generateWorkerId(task.getModule(), taskId);
        if (!StringUtils.hasText(workerId)) {
            return TaskExecuteResult.failure(taskId, null, "workerId生成失败");
        }
        if (TaskStatus.READY.name().equals(task.getStatus()) && !controlService.updateTaskStatus(taskId,
                TaskStatus.READY, TaskStatus.RUNNING, null)) {
            return TaskExecuteResult.failure(taskId, workerId, "任务状态推进RUNNING失败");
        }
        TaskSummary summary = createSummary(task);
        // Task 计数可能来自旧版本或并发旧快照，领取 Batch 前必须先按 Batch 账本纠正，禁止错误计数跳过执行。
        TaskExecuteResult initialSummaryResult = syncSummaryFromAllBatches(taskId, workerId, summary);
        if (initialSummaryResult.hasFailure() || isFinalTaskStatus(initialSummaryResult.getTaskStatus())) {
            return initialSummaryResult;
        }
        if (summary.isFinished()) {
            return finishTask(taskId, workerId, summary);
        }
        int rounds = 0;
        while (!summary.isFinished() && rounds < maxRounds) {
            // 后台调度在同一 task 内每轮领取前也要检查引擎状态，避免窗口关闭后继续领取新 batch。
            if (checkEngineState && !isDispatchRunning()) {
                return successResult(taskId, workerId, summary, TaskStatus.RUNNING);
            }
            if (batchExecutor.hasActiveWork()) {
                // 同步入口也必须等待超时旧执行真正退出，不能在同一调用内立即重新领取。
                return successResult(taskId, workerId, summary, TaskStatus.RUNNING);
            }
            rounds++;
            // 技术细节：批次领取、重试、超时恢复逻辑内聚到 BatchClaimService。
            // 由 BatchClaimService 使用配置的最大领取数，避免 Integer.MAX_VALUE 透传到 JDBC setMaxRows 触发驱动上限。
            List<BatchControl> claimedBatches;
            try {
                claimedBatches = batchClaimService.claimNextBatches(taskId, workerId, 0);
            } catch (RuntimeException e) {
                return TaskExecuteResult.failure(taskId, workerId, "批次领取失败：" + e.getMessage());
            }
            if (CollectionUtils.isEmpty(claimedBatches)) {
                return summarizeWhenNoClaimedBatch(taskId, workerId, summary);
            }
            // 可执行任务可能只是用于汇总“全部 Batch 已终态但 Task 仍为 RUNNING”的断点。
            // 只有真正领取到 Sync Batch 后才退出 Clean 收尾阶段，避免无写入任务反复降低收尾并行度并重复通知 Restore。
            enterSyncCleanPhase();
            batchExecutor.execute(claimedBatches, workerId);
            TaskExecuteResult result = summarizeClaimedBatches(taskId, workerId, claimedBatches, summary);
            if (Objects.nonNull(roundCompletion)) {
                // 每轮Sync/Verify完成后立即提交可清理批次，使Clean与下一轮Sync形成流水并发。
                roundCompletion.run();
            }
            if (result.hasFailure()) {
                return result;
            }
            if (isFinalTaskStatus(result.getTaskStatus())) {
                return result;
            }
        }
        if (summary.isFinished()) {
            return finishTask(taskId, workerId, summary);
        }
        return successResult(taskId, workerId, summary, TaskStatus.RUNNING);
    }

    /**
     * 创建并立即调度数据转储任务。
     * @param request 转储任务请求
     * @return 任务执行结果
     */
    public TaskExecuteResult runTask(TransferRequest request) {
        long syncVerifyStartMillis = System.currentTimeMillis();
        TaskExecuteResult createResult = createTask(request);
        if (createResult.hasFailure() || createResult.isEmptyTask()) {
            createResult.setSyncVerifyMillis(System.currentTimeMillis() - syncVerifyStartMillis);
            return createResult;
        }
        enterSyncCleanPhase();
        TaskExecuteResult result = dispatchTaskBatches(createResult.getTaskId(), Integer.MAX_VALUE, false,
                new Runnable() {
                    /** {@inheritDoc} */
                    @Override
                    public void run() { dispatchCleanDuringSync(); }
                });
        // Future 超时返回不代表批次执行已物理退出；只有真实 Sync 全部结束后才允许通知 Restore。
        if (!batchExecutor.hasActiveWork() && !controlService.hasRunningSyncBatches()) {
            enterTailCleanPhase();
        } else {
            enterSyncCleanPhase();
        }
        long cleanWaitStartMillis = System.currentTimeMillis();
        long syncVerifyMillis = cleanWaitStartMillis - syncVerifyStartMillis;
        while (shouldContinueRunTaskClean(result)) {
            boolean cleanDispatched = dispatchCleanOnce();
            itemCleanExecutor.awaitIdle();
            summarizeCompletedCleanTasks();
            result = summarizeTask(createResult.getTaskId(), result.getWorkerId());
            if (!cleanDispatched && !itemCleanExecutor.hasActiveWork()
                    && TaskStatus.RUNNING.equals(result.getTaskStatus())
                    && !hasAsyncCleanPendingBatch(createResult.getTaskId())) {
                // 没有新 Clean、没有执行中 Clean 且账本也没有异步 Clean 批次，说明同步入口已经无法继续推进。
                break;
            }
        }
        // 两段计时严格以同步批次调度返回为边界，Clean 收尾耗时不包含前面的 Sync/Verify。
        result.setSyncVerifyMillis(syncVerifyMillis);
        result.setCleanWaitMillis(System.currentTimeMillis() - cleanWaitStartMillis);
        return result;
    }

    /**
     * 在Sync/Verify批次轮次之间提交异步Clean。
     * <p>
     * 这里只负责提交，不等待Clean线程池空闲；任务汇总仍由外层调度和最终收尾执行，避免并发重复累计。
     */
    private void dispatchCleanDuringSync() {
        enterSyncCleanPhase();
        dispatchCleanOnce();
    }

    /**
     * 判断同步运行入口是否需要继续驱动异步 Clean。
     *
     * @param result 当前任务执行结果
     * @return true 表示需要继续驱动 Clean
     */
    private boolean shouldContinueRunTaskClean(TaskExecuteResult result) {
        return Objects.nonNull(itemCleanExecutor) && Objects.nonNull(result)
                && !result.hasFailure() && TaskStatus.RUNNING.equals(result.getTaskStatus())
                && (result.getUnfinishedBatchCount() > 0 || itemCleanExecutor.hasActiveWork()
                || hasAsyncCleanPendingBatch(result.getTaskId()));
    }

    /**
     * 生成 workerId。
     * <p>
     * workerId 用于标识执行节点，由引擎层基于 module + taskId + 时间戳生成，不依赖中心化 ID 服务。
     *
     * @param module 业务模块
     * @param taskId 任务 ID
     * @return workerId
     */
    private String generateWorkerId(String module, Long taskId) {
        try {
            // 简单的 workerId 生成策略：module + "_" + taskId + "_" + 时间戳后 8 位
            String timeSuffix = Long.toString(System.currentTimeMillis()).substring(Math.max(0, Long.toString(System.currentTimeMillis()).length() - 8));
            return module + "_" + taskId + "_" + timeSuffix;
        } catch (RuntimeException e) {
            LOGGER.warn("数据转储workerId生成失败，taskId={}", taskId, e);
            return null;
        }
    }

    /**
     * 创建任务汇总。
     *
     * @param task 任务控制记录
     * @return 任务汇总
     */
    private TaskSummary createSummary(TaskControl task) {
        int totalBatchCount = Objects.isNull(task.getTotalBatchCount()) ? 0 : task.getTotalBatchCount();
        int successBatchCount = Objects.isNull(task.getSuccessBatchCount()) ? 0 : task.getSuccessBatchCount();
        int failedBatchCount = Objects.isNull(task.getFailedBatchCount()) ? 0 : task.getFailedBatchCount();
        return new TaskSummary(totalBatchCount, successBatchCount, failedBatchCount);
    }

    /**
     * 汇总已领取批次。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param claimedBatches 已领取批次
     * @param summary 任务汇总
     * @return 任务执行结果
     */
    private TaskExecuteResult summarizeClaimedBatches(Long taskId, String workerId,
            List<BatchControl> claimedBatches, TaskSummary summary) {
        for (BatchControl claimedBatch : claimedBatches) {
            BatchControl latestBatch = controlService.getBatch(claimedBatch.getId());
            if (Objects.isNull(latestBatch)) {
                return TaskExecuteResult.failure(taskId, workerId, "批次控制记录不存在，batchId=" + claimedBatch.getId());
            }
            LOGGER.info("数据转储批次状态汇总，taskId={},batchId={},module={},workerId={},claimTime={},status={}",
                    taskId, latestBatch.getId(), latestBatch.getModule(), workerId,
                    latestBatch.getClaimTime(), latestBatch.getStatus());
        }
        // 逐批增量累计不是幂等操作，统一按任务下全部 Batch 当前终态做绝对对账。
        TaskExecuteResult result = syncSummaryFromAllBatches(taskId, workerId, summary);
        // 每个 Batch 完成后从控制账本读取汇总并输出进度日志，日志异常不影响执行流程。
        try {
            TaskControl progressTask = controlService.getTask(taskId);
            TransferProgress snapshot = TransferProgress.of(controlService, progressTask);
            TransferProgressLogger.logTaskProgress(taskId, snapshot);
        } catch (RuntimeException e) {
            LOGGER.debug("转储任务进度日志输出异常，taskId={}", taskId, e);
        }
        return result;
    }

    /**
     * 汇总指定任务当前批次终态。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @return 任务执行结果
     */
    private TaskExecuteResult summarizeTask(Long taskId, String workerId) {
        TaskControl task = controlService.getTask(taskId);
        if (Objects.isNull(task)) {
            return TaskExecuteResult.failure(taskId, workerId, "任务控制记录不存在");
        }
        TaskSummary summary = createSummary(task);
        TaskStatus currentStatus = resolveTaskStatus(task.getStatus());
        if (isFinalTaskStatus(currentStatus)) {
            // 调度循环和 runTask 可能连续触发绝对对账，已终态任务直接幂等返回。
            return successResult(taskId, workerId, summary, currentStatus);
        }
        TaskExecuteResult result = syncSummaryFromAllBatches(taskId, workerId, summary);
        if (result.hasFailure()) {
            return result;
        }
        if (isFinalTaskStatus(result.getTaskStatus())) {
            return result;
        }
        if (summary.isFinished()) {
            return finishTask(taskId, workerId, summary);
        }
        return successResult(taskId, workerId, summary, TaskStatus.RUNNING);
    }
    /**
     * 汇总没有普通可领取批次时的任务状态。
     * <p>
     * Scheduled Clean 开启后，VERIFY_DONE/CLEANING 批次由 TaskEngine 后续轮次处理，不应被视为调度失败。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param summary 任务汇总
     * @return 任务执行结果
     */
    private TaskExecuteResult summarizeWhenNoClaimedBatch(Long taskId, String workerId, TaskSummary summary) {
        TaskExecuteResult result = syncSummaryFromAllBatches(taskId, workerId, summary);
        if (result.hasFailure()) {
            return result;
        }
        if (isFinalTaskStatus(result.getTaskStatus())) {
            return result;
        }
        if (summary.isFinished()) {
            return finishTask(taskId, workerId, summary);
        }
        if (hasAsyncCleanPendingBatch(taskId)) {
            return successResult(taskId, workerId, summary, TaskStatus.RUNNING);
        }
        return TaskExecuteResult.failure(taskId, workerId, "存在未完成且本阶段不可领取批次");
    }

    /**
     * 判断是否存在异步 Clean 等待或执行中的批次。
     *
     * @param taskId 任务 ID
     * @return 是否存在异步 Clean 批次
     */
    private boolean hasAsyncCleanPendingBatch(Long taskId) {
        return Objects.nonNull(itemCleanExecutor)
                && (!CollectionUtils.isEmpty(controlService.listBatches(taskId, BatchStatus.VERIFY_DONE))
                || !CollectionUtils.isEmpty(controlService.listBatches(taskId, BatchStatus.CLEANING)));
    }

    /**
     * 按批次账本计算任务当前终态汇总。
     *
     * @param taskId 任务 ID
     * @param totalBatchCount 总批次数
     * @return 当前成功和最终失败批次数
     */
    private TaskSummary summaryTask(Long taskId, int totalBatchCount) {
        int doneCount = 0;
        int failedCount = 0;
        List<BatchControl> batches = controlService.listBatchSummaries(taskId);
        if (!CollectionUtils.isEmpty(batches)) {
            for (BatchControl batch : batches) {
                if (BatchStatus.DONE.name().equals(batch.getStatus())) {
                    doneCount++;
                    continue;
                }
                if (!BatchStatus.FAILED.name().equals(batch.getStatus())) {
                    continue;
                }
                if (batchClaimService.isTerminalFailure(batch)) {
                    // FAILED 的终态规则统一委托 BatchClaimService，确保领取与任务汇总使用同一口径。
                    failedCount++;
                }
            }
        }
        return new TaskSummary(totalBatchCount, doneCount, failedCount);
    }

    /**
     * 按当前批次终态绝对对账任务汇总。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param summary 任务汇总
     * @return 任务执行结果
     */
    private TaskExecuteResult syncSummaryFromAllBatches(Long taskId, String workerId, TaskSummary summary) {
        for (int attempt = 0; attempt < MAX_TASK_SUMMARY_RECONCILE_ATTEMPTS; attempt++) {
            TaskSummary latestBatchSummary = summaryTask(taskId, summary.totalBatchCount);
            int doneCount = latestBatchSummary.successBatchCount;
            int failedCount = latestBatchSummary.failedBatchCount;
            int expectedSuccessBatchCount = summary.successBatchCount;
            int expectedFailedBatchCount = summary.failedBatchCount;
            if (controlService.reconcileTaskBatchCounts(taskId, expectedSuccessBatchCount,
                    expectedFailedBatchCount, doneCount, failedCount)) {
                summary.successBatchCount = doneCount;
                summary.failedBatchCount = failedCount;
                return successResult(taskId, workerId, summary, TaskStatus.RUNNING);
            }
            TaskControl latestTask = controlService.getTask(taskId);
            if (Objects.isNull(latestTask)) {
                return TaskExecuteResult.failure(taskId, workerId, "任务批次数CAS冲突后任务记录不存在");
            }
            summary.successBatchCount = normalizeCount(latestTask.getSuccessBatchCount());
            summary.failedBatchCount = normalizeCount(latestTask.getFailedBatchCount());
            TaskStatus latestStatus = resolveTaskStatus(latestTask.getStatus());
            if (isFinalTaskStatus(latestStatus)) {
                return successResult(taskId, workerId, summary, latestStatus);
            }
            if (TaskStatus.RUNNING.equals(latestStatus)
                    && summary.successBatchCount == doneCount
                    && summary.failedBatchCount == failedCount) {
                // 某些 JDBC 驱动按实际变更行计数；目标值已存在时 update=0 仍表示对账已经收敛。
                return successResult(taskId, workerId, summary, TaskStatus.RUNNING);
            }
            // 其他汇总入口已更新计数，基于最新 Task 快照重新读取 Batch 并计算。
        }
        return TaskExecuteResult.failure(taskId, workerId, "任务批次数并发对账冲突超过重试上限");
    }

    /** 将可空批次数归一化为非负整数。 */
    private int normalizeCount(Integer count) {
        return Objects.isNull(count) ? 0 : Math.max(count.intValue(), 0);
    }

    /** 获取最大重试次数。 */
    private int resolveMaxRetryCount() {
        return Objects.isNull(maxRetryCount) || maxRetryCount < 0 ? DEFAULT_MAX_RETRY_COUNT : maxRetryCount;
    }

    /**
     * 获取有效最大领取数量。
     *
     * @param requestMaxClaimCount 请求最大领取数量
     * @return 有效最大领取数量
     */
    private int resolveMaxClaimCount(int requestMaxClaimCount) {
        if (requestMaxClaimCount > 0) {
            return requestMaxClaimCount;
        }
            // TaskEngine 默认单次只领取一个批次，避免过度占用执行线程池
        return 1;
    }

    /**
     * 推进任务最终状态。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param summary 任务汇总
     * @return 任务执行结果
     */
    private TaskExecuteResult finishTask(Long taskId, String workerId, TaskSummary summary) {
        TaskStatus taskStatus = resolveFinalStatus(summary);
        String failReason = createFinalFailReason(taskStatus);
        if (!controlService.updateTaskStatus(taskId, TaskStatus.RUNNING, taskStatus, failReason)) {
            TaskControl latestTask = controlService.getTask(taskId);
            if (Objects.isNull(latestTask)) {
                return TaskExecuteResult.failure(taskId, workerId, "任务状态汇总回写失败且任务记录不存在");
            }
            TaskStatus latestStatus = resolveTaskStatus(latestTask.getStatus());
            if (isFinalTaskStatus(latestStatus)) {
                // 多节点或停止流程可能先完成同一 RUNNING 状态 CAS，按数据库实际终态幂等返回。
                return successResult(taskId, workerId, createSummary(latestTask), latestStatus);
            }
            return TaskExecuteResult.failure(taskId, workerId, "任务状态汇总回写失败");
        }
        // Task 最终状态写回后输出完成日志，计数来自控制账本快照，日志异常不影响执行流程。
        try {
            TaskControl task = controlService.getTask(taskId);
            TransferProgress snapshot = TransferProgress.of(controlService, task);
            long elapsedMs = Objects.nonNull(task) && Objects.nonNull(task.getCreateTime())
                    ? System.currentTimeMillis() - task.getCreateTime().getTime() : 0L;
            TransferProgressLogger.logTaskCompleted(taskId, taskStatus.name(),
                    summary.totalBatchCount, summary.successBatchCount, summary.failedBatchCount,
                    snapshot.getReadCount(), snapshot.getWriteCount(), snapshot.getCleanCount(), elapsedMs);
        } catch (RuntimeException e) {
            LOGGER.debug("转储任务完成日志输出异常，taskId={}", taskId, e);
        }
        return successResult(taskId, workerId, summary, taskStatus);
    }

    /** 解析任务当前状态，未知状态按 RUNNING 继续汇总处理。 */
    private TaskStatus resolveTaskStatus(String status) {
        if (!StringUtils.hasText(status)) {
            return TaskStatus.RUNNING;
        }
        try {
            return TaskStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            return TaskStatus.RUNNING;
        }
    }

    /** 判断任务状态是否已经进入终态。 */
    private boolean isFinalTaskStatus(TaskStatus taskStatus) {
        return TaskStatus.DONE.equals(taskStatus) || TaskStatus.PARTIAL_FAILED.equals(taskStatus)
                || TaskStatus.FAILED.equals(taskStatus) || TaskStatus.STOPPED.equals(taskStatus);
    }
    /** 解析任务最终状态。 */
    private TaskStatus resolveFinalStatus(TaskSummary summary) {
        if (summary.successBatchCount == summary.totalBatchCount) {
            return TaskStatus.DONE;
        }
        if (summary.successBatchCount == 0 && summary.failedBatchCount == summary.totalBatchCount) {
            return TaskStatus.FAILED;
        }
        return TaskStatus.PARTIAL_FAILED;
    }

    /** 创建最终失败原因。 */
    private String createFinalFailReason(TaskStatus taskStatus) {
        if (TaskStatus.PARTIAL_FAILED.equals(taskStatus)) {
            return "存在失败批次";
        }
        if (TaskStatus.FAILED.equals(taskStatus)) {
            return "全部批次失败";
        }
        return null;
    }

    /**
     * 创建成功执行结果。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param summary 任务汇总
     * @param taskStatus 任务状态
     * @return 任务执行结果
     */
    private TaskExecuteResult successResult(Long taskId, String workerId, TaskSummary summary,
            TaskStatus taskStatus) {
        return TaskExecuteResult.success(taskId, workerId, summary.totalBatchCount, summary.successBatchCount,
                summary.failedBatchCount, summary.unfinishedBatchCount(), taskStatus);
    }

    /** 任务汇总。 */
    private static class TaskSummary {
        /** 总批次数。 */
        private final int totalBatchCount;
        /** 成功批次数。 */
        private int successBatchCount;
        /** 失败批次数。 */
        private int failedBatchCount;

        /** 创建任务汇总。 */
        private TaskSummary(int totalBatchCount, int successBatchCount, int failedBatchCount) {
            this.totalBatchCount = totalBatchCount;
            this.successBatchCount = successBatchCount;
            this.failedBatchCount = failedBatchCount;
        }

        /** 判断任务是否完成。 */
        private boolean isFinished() { return successBatchCount + failedBatchCount >= totalBatchCount; }

        /** 获取未完成批次数。 */
        private int unfinishedBatchCount() { return Math.max(totalBatchCount - successBatchCount - failedBatchCount, 0); }
    }
}
