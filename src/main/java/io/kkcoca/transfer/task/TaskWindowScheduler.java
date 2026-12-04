package io.kkcoca.transfer.task;

import io.kkcoca.transfer.DispatchCompletionListener;
import io.kkcoca.transfer.WindowTaskStarter;
import io.kkcoca.transfer.EngineState;
import io.kkcoca.transfer.database.DatabaseRuntime;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchLifecycle;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import io.kkcoca.transfer.window.TimeWindow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.LocalTime;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 统一任务窗口调度器。
 * <p>
 * 承载数据转储的统一状态机（IDLE/RUNNING/DRAINING），负责：
 * <ul>
 *   <li>窗口状态流转（IDLE → RUNNING → DRAINING → IDLE）</li>
 *   <li>窗口定时唤醒（到达 windowStart 自动开始调度）</li>
 *   <li>收尾缓冲调度（到达 windowEnd - shutdownBufferMinutes 进入 DRAINING）</li>
 *   <li>手动停止抑制（manualStop 标记影响当前窗口周期）</li>
 *   <li>立即请求触发后持续调度到任务收敛</li>
 * </ul>
 * 通过注入 {@link TaskEngine} 的调度控制能力（startDispatch/stopDispatch/hasActiveBatches/hasDispatchableTasks）
 * 驱动任务执行引擎的启动和停止，但不直接参与批次领取、执行、汇总。
 * <p>
 * 职责边界：
 * <ul>
 *   <li>只管理调度生命周期和触发策略，不访问批次队列、Producer、Sync、Clean、Verify</li>
 *   <li>只依赖 TaskEngine 的三个调度控制方法，不依赖其内部实现</li>
 *   <li>不处理任务创建、批次领取、执行、汇总、重试等执行主链路逻辑</li>
 * </ul>
 *
 * @author by AI.Coding
 * @date 2026-06-04
 */
public class TaskWindowScheduler implements io.kkcoca.transfer.TransferScheduler {

    /** 日志记录器。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(TaskWindowScheduler.class);
    /** 运行状态检查间隔秒数。 */
    private static final long COMPLETION_CHECK_INTERVAL_SECONDS = 5L;
    /** 服务关闭时等待异步数据库调优恢复的最长分钟数。 */
    private static final long DATABASE_TUNING_RESTORE_SHUTDOWN_TIMEOUT_MINUTES = 30L;
    /** 服务关闭时等待 Sync/Clean 收敛的最长分钟数。 */
    private static final long ACTIVE_WORK_SHUTDOWN_TIMEOUT_MINUTES = 30L;
    /** 服务关闭时检查活跃工作的间隔毫秒数。 */
    private static final long ACTIVE_WORK_CHECK_INTERVAL_MILLIS = 200L;

    /** 引擎当前状态（IDLE/RUNNING/DRAINING）。 */
    private volatile EngineState state = EngineState.IDLE;

    /** 定时执行窗口配置。 */
    private TimeWindow configuredWindow;

    /** 当前调度周期使用的活动窗口。 */
    private TimeWindow activeWindow;

    /** 窗口定时器，引擎内部属性，用于定时唤醒和 DRAINING 调度。 */
    private final ScheduledExecutorService windowTimer;

    /** 单次调度对应的数据库调优生命周期。 */
    private final DatabaseDispatchLifecycle databaseDispatchLifecycle;

    /** 串行化调度状态迁移，并在数据库切换期间阻止新的 Dispatch 启动。 */
    private final Object dispatchLifecycleMonitor = new Object();

    /** 收敛等待会短暂释放生命周期锁，但期间仍禁止新调度进入。 */
    private boolean quiescenceInProgress;

    /** 关闭流程只允许执行一次。 */
    private final AtomicBoolean shutdownStarted = new AtomicBoolean(false);

    /** 最近一次调度启动失败原因，立即执行编排据此决定是否允许回滚数据源。 */
    private volatile DispatchStartFailure lastDispatchStartFailure = DispatchStartFailure.NONE;

    /** 最近一次准入是否正常完成空范围 Task，随请求重置。 */
    private volatile boolean lastDispatchEmpty;

    public boolean isLastDispatchEmpty() { return lastDispatchEmpty; }

    /** 手动停止标记，只影响当前窗口周期，下一个周期自动清除。 */
    private volatile boolean manualStop = false;

    /** DRAINING 定时调度 Future。 */
    private ScheduledFuture<?> drainScheduledFuture;

    /** 下一个窗口周期的定时调度 Future，stopNow 时需取消。 */
    private ScheduledFuture<?> nextWindowScheduledFuture;

    /** 窗口调度代次，配置替换后用于拒绝已经开始执行的旧定时回调。 */
    private long windowScheduleGeneration;

    /** DRAINING 监控 Future，用于检查活跃批次完成状态。 */
    private ScheduledFuture<?> drainingMonitorFuture;

    /** 立即执行完成监控 Future。 */
    private ScheduledFuture<?> immediateCompletionMonitorFuture;

    /** 立即执行零延迟调度 Future，将 beginDispatch 推迟到 windowTimer 线程执行。 */
    private ScheduledFuture<?> immediateDispatchScheduledFuture;

    /** 任务执行引擎（仅依赖调度控制能力）。 */
    private TaskEngine taskEngine;

    /** 数据库运行环境，用于调度准入和数据库调优。 */
    private DatabaseRuntime databaseRuntime;

    /** 窗口任务启动器，用于在新窗口开始时创建本次转储任务。 */
    private WindowTaskStarter windowTaskStarter;

    /** 当前调度周期开始时间。 */
    private long dispatchStartTimeMillis;

    /** 调度周期完成监听器。 */
    private DispatchCompletionListener dispatchCompletionListener;

    /** 关闭时等待活跃工作的超时毫秒数，测试可缩短。 */
    private long activeWorkShutdownTimeoutMillis =
            TimeUnit.MINUTES.toMillis(ACTIVE_WORK_SHUTDOWN_TIMEOUT_MINUTES);

    /** 关闭时等待 Restore 的超时毫秒数，测试可缩短。 */
    private long databaseTuningRestoreShutdownTimeoutMillis =
            TimeUnit.MINUTES.toMillis(DATABASE_TUNING_RESTORE_SHUTDOWN_TIMEOUT_MINUTES);

    /**
     * 创建生产调度器。
     */
    public TaskWindowScheduler() {
        this(Executors.newSingleThreadScheduledExecutor(), new DatabaseDispatchLifecycle());
    }

    /**
     * 创建可注入线程池的调度器，供同包测试验证关闭语义。
     *
     * @param windowTimer 窗口定时器
     * @param databaseTuningRestoreExecutor 数据库调优恢复线程池
     */
    TaskWindowScheduler(ScheduledExecutorService windowTimer, ExecutorService databaseTuningRestoreExecutor) {
        this(windowTimer, new DatabaseDispatchLifecycle(databaseTuningRestoreExecutor));
    }

    TaskWindowScheduler(ScheduledExecutorService windowTimer,
            DatabaseDispatchLifecycle databaseDispatchLifecycle) {
        this.windowTimer = windowTimer;
        this.databaseDispatchLifecycle = databaseDispatchLifecycle;
    }


    /**
     * 设置任务执行引擎。
     *
     * @param taskEngine 任务执行引擎
     */
    public void setTaskEngine(TaskEngine taskEngine) {
        this.taskEngine = taskEngine;
        if (Objects.nonNull(taskEngine)) {
            taskEngine.setSyncTailPhaseListener(new Runnable() {
                /** {@inheritDoc} */
                @Override
                public void run() {
                    handleSyncTailPhaseEntered();
                }
            });
        }
    }

    /**
     * Sync 进入 Clean 收尾阶段时立即并行恢复 SYNC_DONE 对应调优。
     * <p>
     * 该回调与数据库切换共用生命周期锁，关闭阶段不会再提交新的恢复任务。
     */
    private void handleSyncTailPhaseEntered() {
        synchronized (dispatchLifecycleMonitor) {
            // DRAINING只停止新Sync领取，最后一波写入结束后仍应立即与Clean并行恢复调优。
            if (state == EngineState.IDLE || Objects.isNull(activeWindow)) {
                return;
            }
            databaseDispatchLifecycle.onSyncDone();
        }
    }

    /** 设置数据库运行环境。 */
    public void setDatabaseRuntime(DatabaseRuntime databaseRuntime) {
        this.databaseRuntime = databaseRuntime;
        this.databaseDispatchLifecycle.setDatabaseRuntime(databaseRuntime);
    }

    /**
     * 设置窗口任务启动器。
     *
     * @param windowTaskStarter 窗口任务启动器
     */
    public void setWindowTaskStarter(WindowTaskStarter windowTaskStarter) {
        this.windowTaskStarter = windowTaskStarter;
    }

    /**
     * 设置调度周期完成监听器。
     *
     * @param dispatchCompletionListener 调度周期完成监听器
     */
    public void setDispatchCompletionListener(DispatchCompletionListener dispatchCompletionListener) {
        this.dispatchCompletionListener = dispatchCompletionListener;
    }

    /**
     * 在数据库配置或升级操作期间阻止新的 Dispatch 启动。
     * <p>
     * 操作内部可能重新进入调度器状态迁移，因此使用调度器私有的可重入监视器。
     *
     * @param action 需要与 Dispatch 启动串行执行的操作
     * @param <T> 操作返回值类型
     * @return 操作结果
     */
    public <T> T executeWithDispatchStartBlocked(Supplier<T> action) {
        Objects.requireNonNull(action, "串行操作不能为空");
        synchronized (dispatchLifecycleMonitor) {
            return action.get();
        }
    }


    /**
     * 初始化窗口配置。
     * <p>
     * 引擎启动时调用：设置时间窗口配置。
     * 若当前时间在窗口内且有可调度任务 → beginDispatch()
     * 否则 → scheduleNextWindow()
     *
     * @param config 时间窗口配置
     */
    public void initWindow(TimeWindow config) {
        synchronized (dispatchLifecycleMonitor) {
            if (Objects.isNull(config)) {
                LOGGER.warn("时间窗口配置为 null，调度器保持 IDLE");
                return;
            }
            // 配置替换必须同时使已开始执行但尚未进入生命周期锁的旧回调失效。
            windowScheduleGeneration++;
            cancelNextWindowFuture();
            this.configuredWindow = config;
            if (state != EngineState.IDLE || quiescenceInProgress) {
                // 配置变更只更新后续周期，不重置当前任务、活动窗口及收尾监控。
                scheduleNextWindow();
                return;
            }
            if (!isEngineReady()) {
                LOGGER.info("数据转储引擎未就绪，跳过窗口恢复判断，等待下一个窗口周期");
                scheduleNextWindow();
                return;
            }
            try {
                // 启动时判断是否在窗口内且有可恢复工作，覆盖 Clean-only 中间态。
                if (isCurrentlyInWindow() && hasIncompleteTasks()) {
                    LOGGER.info("启动时在窗口内且有可恢复任务，立即恢复调度");
                    beginDispatch();
                } else {
                    LOGGER.info("启动时不在窗口内或无可恢复任务，等待下一个窗口周期");
                    scheduleNextWindow();
                }
            } catch (RuntimeException e) {
                // 恢复查询失败时不得按“无任务”处理，否则可能创建重复 Task。
                state = EngineState.IDLE;
                LOGGER.warn("窗口重启恢复判断失败，调度器保持 IDLE 并等待下一个窗口", e);
                scheduleNextWindow();
            }
        }
    }

    /** 判断相同窗口是否仍在调度，避免仅根据持久化配置跳过重启后的窗口注册。 */
    public boolean isWindowConfigured(TimeWindow config) {
        synchronized (dispatchLifecycleMonitor) {
            return config != null && config.equals(configuredWindow) && !manualStop
                    && (state != EngineState.IDLE || (nextWindowScheduledFuture != null
                    && !nextWindowScheduledFuture.isDone()));
        }
    }

    /**
     * 清除窗口配置。
     * <p>
     * REST 停止模式清除配置时调用，确保调度器内部状态与外部配置一致。
     * 清除后不再自动调度后续窗口周期；当前运行周期仍按 RUNNING/DRAINING 状态完成收尾。
     */
    public void clearWindowConfig() {
        synchronized (dispatchLifecycleMonitor) {
            // 清除配置时递增代次，确保 cancel(false) 无法拦截的旧回调也会自行退出。
            windowScheduleGeneration++;
            this.configuredWindow = null;
            // 清除 manualStop 标记：窗口配置被清除后无后续周期，manualStop 应同步重置
            this.manualStop = false;
            cancelDrainFuture();
            cancelNextWindowFuture();
            if (state == EngineState.IDLE) {
                // 空闲状态没有需要保留的当前周期监控，可以同步释放全部完成检查任务。
                cancelDrainingMonitor();
                cancelImmediateCompletionMonitor();
                cancelImmediateDispatchScheduled();
            } else {
                // 停止请求会先进入DRAINING；这里只清除后续窗口，必须保留当前周期的收尾和Restore。
                LOGGER.info("时间窗口配置已清除，保留当前{}周期的完成监控", state);
            }
            LOGGER.info("时间窗口配置已清除，调度器不再自动调度");
        }
    }

    /**
     * 开始窗口调度：IDLE → RUNNING。
     * <p>
     * 启动 dispatchLoop + 调度 DRAINING 定时（窗口结束前 shutdownBufferMinutes 分钟）。
     */
    public void beginDispatch() {
        beginDispatch(configuredWindow, true);
    }

    /**
     * 立即触发统一调度流程。
     * <p>
     * 调度器负责创建或恢复Task、Prepare、后台Dispatch、自动DRAINING和Restore。
     *
     * @return true表示任务已进入后台调度
     */
    public boolean beginImmediateDispatch() {
        return beginDispatch(TimeWindow.unlimited(), true);
    }

    /**
     * 零延迟调度 beginDispatch 到 windowTimer，使立即执行与定时窗口执行路径统一。
     * <p>
     * HTTP 请求只保存配置和注册定时器，beginDispatch 的调优、Task 创建和后台调度
     * 全部在 windowTimer 线程执行，与定时窗口到期触发的路径完全一致。
     *
     * @return true 表示已成功注册立即执行调度
     */
    public boolean scheduleImmediateDispatch() {
        synchronized (dispatchLifecycleMonitor) {
            if (state != EngineState.IDLE) {
                LOGGER.info("调度器不在 IDLE 状态，忽略立即执行调度");
                return false;
            }
            if (Objects.isNull(windowTimer)) {
                LOGGER.warn("窗口定时器为 null，无法调度立即执行");
                return false;
            }
            cancelImmediateDispatchScheduled();
            lastDispatchStartFailure = DispatchStartFailure.NONE;
            lastDispatchEmpty = false;
            immediateDispatchScheduledFuture = windowTimer.schedule(new Runnable() {
                @Override
                public void run() {
                    synchronized (dispatchLifecycleMonitor) {
                        immediateDispatchScheduledFuture = null;
                        if (state != EngineState.IDLE) {
                            LOGGER.info("立即执行调度触发时不在 IDLE 状态，跳过");
                            return;
                        }
                        beginDispatch(TimeWindow.unlimited(), true);
                    }
                }
            }, 0, TimeUnit.MILLISECONDS);
            LOGGER.info("已调度立即执行，零延迟触发 beginDispatch");
            return true;
        }
    }

    /** 取消已注册的立即执行调度 Future。 */
    private void cancelImmediateDispatchScheduled() {
        if (Objects.nonNull(immediateDispatchScheduledFuture)) {
            immediateDispatchScheduledFuture.cancel(false);
            immediateDispatchScheduledFuture = null;
        }
    }

    /**
     * 启动时恢复控制账本中的未完成任务，不创建新的 Task。
     *
     * @return true 表示已经启动恢复调度
     */
    public boolean resumeIncompleteTasks() {
        return beginDispatch(TimeWindow.unlimited(), false);
    }
    /** 获取最近一次调度启动失败原因。 */
    public DispatchStartFailure getLastDispatchStartFailure() {
        return lastDispatchStartFailure;
    }

    /**
     * 启动统一调度流程。
     *
     * @param executionWindow 本次执行使用的活动窗口
     * @param createTaskWhenMissing 无可调度任务时是否创建窗口任务
     * @return true表示已启动后台调度
     */
    private boolean beginDispatch(TimeWindow executionWindow, boolean createTaskWhenMissing) {
        synchronized (dispatchLifecycleMonitor) {
            if (quiescenceInProgress) return false;
            lastDispatchStartFailure = DispatchStartFailure.NONE;
            lastDispatchEmpty = false;
            if (state != EngineState.IDLE) {
                lastDispatchStartFailure = DispatchStartFailure.REJECTED;
                LOGGER.info("调度器已在 {} 状态，忽略 beginDispatch", state);
                return false;
            }
            if (Objects.isNull(executionWindow)) {
                lastDispatchStartFailure = DispatchStartFailure.REJECTED;
                LOGGER.warn("执行窗口未配置，无法启动调度");
                return false;
            }
            if (!isEngineReady()) {
                lastDispatchStartFailure = DispatchStartFailure.REJECTED;
                LOGGER.info("数据转储引擎未就绪，忽略本次窗口启动");
                scheduleNextWindowIfNecessary(executionWindow);
                return false;
            }
            if (Objects.isNull(taskEngine)) {
                lastDispatchStartFailure = DispatchStartFailure.REJECTED;
                LOGGER.warn("任务引擎未配置，无法启动窗口调度");
                scheduleNextWindowIfNecessary(executionWindow);
                return false;
            }
            boolean hasRecoveryWork;
            try {
                hasRecoveryWork = hasIncompleteTasks();
            } catch (RuntimeException e) {
                // 账本不可用时保持 IDLE，禁止把查询失败误判成“没有旧任务”并创建重复 Task。
                lastDispatchStartFailure = DispatchStartFailure.LEDGER_QUERY_FAILED;
                LOGGER.warn("窗口任务恢复判断失败，跳过本次窗口调度", e);
                scheduleNextWindowIfNecessary(executionWindow);
                return false;
            }
            if (!hasRecoveryWork && !createTaskWhenMissing) {
                lastDispatchStartFailure = DispatchStartFailure.REJECTED;
                LOGGER.warn("当前无可恢复任务且禁止创建新任务，跳过本次窗口调度");
                scheduleNextWindowIfNecessary(executionWindow);
                return false;
            }
            // 先完成数据库调优再创建新Task，调优失败时不能在源库遗留一个后续可恢复的空转任务。
            if (!databaseDispatchLifecycle.beforeDispatch()) {
                lastDispatchStartFailure = DispatchStartFailure.DATABASE_TUNING_PREPARE_FAILED;
                LOGGER.warn("数据库调优prepare失败，跳过本次窗口调度");
                scheduleNextWindowIfNecessary(executionWindow);
                return false;
            }
            TaskExecuteResult createdTask = hasRecoveryWork ? null : startTaskAfterPrepare(executionWindow);
            if (!hasRecoveryWork && (createdTask == null || !createdTask.isSuccess() || createdTask.hasFailure())) {
                // 启动失败返回后编排层会立即回滚数据源，Restore 必须在当前目标连接仍有效时同步完成。
                boolean restored = databaseDispatchLifecycle.restoreAfterTaskStartFailure();
                lastDispatchStartFailure = restored
                        ? DispatchStartFailure.TASK_CREATION_FAILED
                        : DispatchStartFailure.DATABASE_TUNING_RESTORE_COMPENSATION_FAILED;
                LOGGER.warn("窗口任务创建失败，已执行数据库调优恢复补偿并跳过本次窗口调度");
                scheduleNextWindowIfNecessary(executionWindow);
                return false;
            }
            if (createdTask != null && createdTask.isEmptyTask()) {
                // 没有 Batch，不启动后台执行，也不能将临时调优留到窗口结束。
                if (!databaseDispatchLifecycle.restoreAfterEmptyTask()) {
                    lastDispatchStartFailure = DispatchStartFailure.DATABASE_TUNING_RESTORE_COMPENSATION_FAILED;
                    if (databaseRuntime != null) databaseRuntime.block("空范围Task数据库调优恢复失败");
                    scheduleNextWindowIfNecessary(executionWindow);
                    return false;
                }
                lastDispatchEmpty = true;
                LOGGER.info("本次无符合条件的可转储数据，Task已完成，未执行写入、校验或清理，taskId={}",
                        createdTask.getTaskId());
                scheduleNextWindowIfNecessary(executionWindow);
                return true;
            }
            activeWindow = executionWindow;
            dispatchStartTimeMillis = System.currentTimeMillis();
            state = EngineState.RUNNING;
            LOGGER.info("调度器进入 RUNNING 状态，活动窗口={}", activeWindow);
            if (!startTaskEngineDispatch(executionWindow)) {
                return false;
            }
            if (activeWindow.isLimited()) {
                // 定时窗口：在窗口结束前安排一次性 DRAINING 触发作为安全兜底。
                // 若 dispatchLoop 在此之前检测到调度完成，事件驱动回调会先行触发 beginDraining。
                scheduleDraining();
            }
            // 无限窗口（立即执行）：不安排轮询，由 dispatchLoop 事件驱动触发 beginDraining。
            return true;
        }
    }

    /**
     * 启动后台调度，并在启动异常时同步撤销调度状态和数据库调优。
     *
     * @param executionWindow 本次执行窗口
     * @return true表示后台调度已成功启动
     */
    private boolean startTaskEngineDispatch(TimeWindow executionWindow) {
        try {
            // 传入调度完成回调，dispatchLoop 检测到无待执行任务且无活跃批次时事件驱动触发 beginDraining，
            // 替代原先5秒轮询，使立即执行与定时窗口执行路径统一。
            taskEngine.startDispatch(this::beginDraining);
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("后台调度启动失败，开始执行停止调度和数据库调优恢复补偿", e);
            taskEngine.stopDispatch();
            boolean restored = databaseDispatchLifecycle.restoreAfterTaskStartFailure();
            activeWindow = null;
            dispatchStartTimeMillis = 0L;
            state = EngineState.IDLE;
            lastDispatchStartFailure = restored
                    ? DispatchStartFailure.DISPATCH_START_FAILED
                    : DispatchStartFailure.DATABASE_TUNING_RESTORE_COMPENSATION_FAILED;
            scheduleNextWindowIfNecessary(executionWindow);
            return false;
        }
    }

    /**
     * 开始收尾阶段：RUNNING → DRAINING。
     * <p>
     * 停止领取新批次（TaskEngine.stopDispatch），已在运行的批次继续执行直到完成。
     * 启动DRAINING监控，当无活跃批次时提交数据库调优恢复并完成当前调度周期。
     */
    public void beginDraining() {
        synchronized (dispatchLifecycleMonitor) {
            if (state != EngineState.RUNNING) {
                LOGGER.info("调度器不在 RUNNING 状态，忽略 beginDraining");
                return;
            }
            state = EngineState.DRAINING;
            LOGGER.info("调度器进入 DRAINING 状态，停止领取新批次");
            if (Objects.nonNull(taskEngine)) {
                taskEngine.stopDispatch();
            }
            cancelImmediateCompletionMonitor();
                cancelImmediateDispatchScheduled();
            // 启动DRAINING监控：当无活跃批次时提交数据库调优恢复并按触发模式完成当前周期。
            scheduleDrainingMonitor();
        }
    }

    /**
     * 停止继续领取并进入收尾：RUNNING → DRAINING。
     * <p>
     * 已领取批次继续完成，DRAINING监控负责最终状态汇总和数据库调优恢复。
     */
    public void stopNow() {
        synchronized (dispatchLifecycleMonitor) {
            if (state == EngineState.IDLE) {
                LOGGER.info("调度器已在 IDLE 状态，忽略 stopNow");
                return;
            }
            manualStop = true;
            cancelDrainFuture();
            cancelNextWindowFuture();
            cancelImmediateCompletionMonitor();
                cancelImmediateDispatchScheduled();
            if (state == EngineState.DRAINING) {
                LOGGER.info("调度器已在 DRAINING 状态，保持现有收尾流程");
                return;
            }
            state = EngineState.DRAINING;
            if (Objects.nonNull(taskEngine)) {
                taskEngine.stopDispatch();
            }
            scheduleDrainingMonitor();
            LOGGER.info("调度器手动停止继续领取，进入 DRAINING 状态，manualStop=true");
        }
    }

    /**
     * 停止领取并等待当前调度完全退出，供数据库环境切换使用。
     * 数据库连接不能在旧批次仍持有时切换；该方法只返回“已安全收敛”，
     * 超时则由调用方保持原环境并返回忙碌状态。
     */
    public boolean stopAndAwaitQuiescence(long timeoutMillis) {
        synchronized (dispatchLifecycleMonitor) {
            if (quiescenceInProgress) return false;
            quiescenceInProgress = true;
            try {
                return awaitQuiescence(timeoutMillis);
            } finally {
                quiescenceInProgress = false;
            }
        }
    }

    private boolean awaitQuiescence(long timeoutMillis) {
        if (taskEngine != null && taskEngine.isDispatchRunning()) {
            taskEngine.stopDispatch();
        }
        stopNow();
        if (taskEngine == null || !isEngineReady()) {
            return state == EngineState.IDLE && !isDatabaseTuningRestoreRunning();
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        try {
            while (System.nanoTime() < deadline) {
                if (taskEngine.isDispatchStopped()) {
                    if (state == EngineState.DRAINING) checkDrainingCompletion();
                    if (state == EngineState.IDLE && !taskEngine.hasActiveBatches()
                            && !isDatabaseTuningRestoreRunning()) return true;
                }
                // 让旧调度线程完成尾段通知；准入标记保证此时不会启动新任务。
                dispatchLifecycleMonitor.wait(Math.min(ACTIVE_WORK_CHECK_INTERVAL_MILLIS,
                        Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()))));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            LOGGER.warn("等待旧任务收敛失败", e);
        }
        return false;
    }

    /**
     * 获取调度器当前状态。
     *
     * @return 调度器状态
     */
    public EngineState getState() {
        return state;
    }

    /**
     * 判断异步数据库调优恢复是否仍在执行。
     *
     * @return true 表示 Restore Future 尚未完成
     */
    public boolean isDatabaseTuningRestoreRunning() {
        return databaseDispatchLifecycle.isRestoreRunning();
    }

    /**
     * 获取手动停止标记。
     *
     * @return 是否手动停止
     */
    public boolean isManualStop() {
        return manualStop;
    }

    /**
     * 判断当前是否为立即触发的后台调度。
     *
     * @return true表示立即任务仍在RUNNING或DRAINING
     */
    public boolean isImmediateDispatch() {
        return Objects.nonNull(activeWindow) && activeWindow.isUnlimited() && state != EngineState.IDLE;
    }

    /**
     * 关闭窗口调度器内部定时线程。
     * <p>
     * Spring 容器销毁调度器时调用，避免自建定时线程在服务关闭后继续存活。
     */
    public void shutdown() {
        if (!shutdownStarted.compareAndSet(false, true)) {
            return;
        }

        boolean restoreRequired;
        synchronized (dispatchLifecycleMonitor) {
            // 活动窗口表示 Prepare 已成功，关闭前必须补齐 Restore；已提前提交的 Restore 也需要等待。
            restoreRequired = Objects.nonNull(activeWindow) || databaseDispatchLifecycle.hasSubmittedRestore();
            state = EngineState.DRAINING;
            // 服务关闭后所有尚未进入生命周期锁的窗口回调都必须失效。
            windowScheduleGeneration++;
            cancelDrainFuture();
            cancelNextWindowFuture();
            cancelDrainingMonitor();
            cancelImmediateCompletionMonitor();
                cancelImmediateDispatchScheduled();
            if (Objects.nonNull(taskEngine)) {
                taskEngine.stopDispatch();
            }
            // 必须在释放生命周期守卫前关闭常规Restore入口，阻止Sync-tail回调在关闭期间重新提交。
            databaseDispatchLifecycle.beginShutdown();
            // 关闭定时入口，后续收敛由当前关闭线程串行完成。
            windowTimer.shutdownNow();
        }

        boolean activeWorkCompleted = awaitActiveWorkOnShutdown();
        if (!activeWorkCompleted) {
            // 真实Sync callable仍可能忽略中断并继续写目标库，此时DDL恢复会与写入并发，必须留待下次启动恢复。
            LOGGER.error("服务关闭等待Sync/Clean收敛超时或被中断，跳过不安全的数据库DDL恢复");
            boolean restoreSettled = databaseDispatchLifecycle.awaitRestoreOnShutdown(
                    databaseTuningRestoreShutdownTimeoutMillis);
            if (restoreSettled) {
                databaseDispatchLifecycle.onUnsafeShutdown();
            } else {
                LOGGER.warn("已有数据库调优恢复未能安全结束，跳过SHUTDOWN_UNSAFE通知");
            }
        } else if (restoreRequired) {
            databaseDispatchLifecycle.onSafeShutdown();
            databaseDispatchLifecycle.awaitRestoreOnShutdown(databaseTuningRestoreShutdownTimeoutMillis);
        }
        databaseDispatchLifecycle.shutdown();

        synchronized (dispatchLifecycleMonitor) {
            state = EngineState.IDLE;
            activeWindow = null;
            dispatchStartTimeMillis = 0L;
        }
    }

    /**
     * 服务关闭时先等待调度循环退出，再等待已领取的 Sync/Clean 工作收敛。
     *
     * @return true 表示所有活跃工作已完成
     */
    private boolean awaitActiveWorkOnShutdown() {
        if (Objects.isNull(taskEngine) || !isEngineReady()) {
            // 未配置真实数据源时不存在可收敛任务，也不能访问控制账本。
            return true;
        }
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(activeWorkShutdownTimeoutMillis);
        long dispatchWaitMillis = remainingMillis(deadlineNanos);
        if (dispatchWaitMillis <= 0L
                || !taskEngine.awaitDispatchStopped(dispatchWaitMillis, TimeUnit.MILLISECONDS)) {
            return false;
        }
        while (remainingMillis(deadlineNanos) > 0L) {
            try {
                // 调度循环停止后仍要继续补领 Clean backlog，确保关闭等待能够真正收敛。
                if (!taskEngine.continueCleanDuringDraining()) {
                    LOGGER.warn("服务关闭推进 Clean 完成任务汇总失败，继续等待重试");
                }
                if (!taskEngine.hasActiveBatches() && taskEngine.summarizeCompletedCleanTasks()) {
                    return true;
                }
            } catch (RuntimeException e) {
                // 控制账本瞬时异常时继续有界重试，超时后仍会进入 Restore 兜底。
                LOGGER.warn("服务关闭检查 Sync/Clean 活跃工作失败，继续等待", e);
            }
            long sleepMillis = Math.min(ACTIVE_WORK_CHECK_INTERVAL_MILLIS, remainingMillis(deadlineNanos));
            if (sleepMillis <= 0L) {
                break;
            }
            try {
                Thread.sleep(sleepMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOGGER.warn("服务关闭等待 Sync/Clean 收敛时线程被中断", e);
                return false;
            }
        }
        LOGGER.error("服务关闭等待 Sync/Clean 收敛超时，等待毫秒数={}", activeWorkShutdownTimeoutMillis);
        return false;
    }

    /**
     * 计算关闭截止时间前的剩余毫秒数。
     *
     * @param deadlineNanos 截止纳秒时间
     * @return 剩余毫秒数
     */
    private long remainingMillis(long deadlineNanos) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
            return 0L;
        }
        return Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
    }

    /**
     * 设置关闭等待超时，仅供同包测试缩短阻塞时间。
     *
     * @param activeWorkTimeoutMillis 活跃工作超时毫秒数
     * @param restoreTimeoutMillis Restore 超时毫秒数
     */
    void setShutdownTimeoutMillis(long activeWorkTimeoutMillis, long restoreTimeoutMillis) {
        this.activeWorkShutdownTimeoutMillis = activeWorkTimeoutMillis;
        this.databaseTuningRestoreShutdownTimeoutMillis = restoreTimeoutMillis;
    }

    /**
     * 调度 DRAINING 定时。
     * <p>
     * 在窗口结束前 shutdownBufferMinutes 分钟触发 beginDraining()。
     */
    private void scheduleDraining() {
        if (Objects.isNull(activeWindow) || activeWindow.isUnlimited() || Objects.isNull(windowTimer)) {
            LOGGER.warn("时间窗口配置或定时器为 null，无法调度 DRAINING");
            return;
        }
        // 计算从当前时间到 drainTime 的延迟
        long delayMs = calculateDelayToDrainTime();
        if (delayMs <= 0) {
            // 已在 drainTime 之后，立即进入 DRAINING
            LOGGER.info("当前时间已超过 drainTime，立即进入 DRAINING");
            beginDraining();
            return;
        }
        drainScheduledFuture = windowTimer.schedule(new Runnable() {
            @Override
            public void run() {
                beginDraining();
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        LOGGER.info("已调度 DRAINING 定时，延迟 {} 毫秒", delayMs);
    }

    /**
     * 调度下一个窗口周期的定时唤醒。
     * <p>
     * 计算到下一个 windowStart 的延迟，清除 manualStop 标记（新周期自动恢复）。
     */
    private void scheduleNextWindow() {
        // windowTimer 是调度器内部属性，不可为 null
        if (Objects.isNull(configuredWindow)) {
            LOGGER.warn("时间窗口配置为 null，无法调度下一个窗口");
            return;
        }
        long delayMs = calculateDelayToNextWindowStart();
        if (delayMs <= 0) {
            delayMs = 1000; // 至少等待 1 秒避免立即触发
        }
        // 同一配置代次只保留一个下一窗口 Future，避免失败重调度重复排队。
        cancelNextWindowFuture();
        final long scheduledGeneration = windowScheduleGeneration;
        // 保存 Future，以便 stopNow() 可以取消已排队的定时任务
        nextWindowScheduledFuture = windowTimer.schedule(new Runnable() {
            @Override
            public void run() {
                synchronized (dispatchLifecycleMonitor) {
                    if (scheduledGeneration != windowScheduleGeneration || Objects.isNull(configuredWindow)) {
                        LOGGER.info("忽略已过期的窗口定时回调，scheduledGeneration={},currentGeneration={}",
                                scheduledGeneration, windowScheduleGeneration);
                        return;
                    }
                    // 当前回调已经取得执行权，先清空引用，失败重调度才能登记新的 Future。
                    nextWindowScheduledFuture = null;
                    if (state != EngineState.IDLE || quiescenceInProgress) {
                        LOGGER.info("前一调度周期尚未结束，保留当前任务并安排下一定时周期");
                        scheduleNextWindow();
                        return;
                    }
                    manualStop = false;
                    LOGGER.info("新窗口周期开始，manualStop 已清除");
                    beginDispatch();
                }
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        LOGGER.info("已调度下一个窗口周期，延迟 {} 毫秒", delayMs);
    }

    /**
     * 仅为定时窗口模式安排下一个周期。
     *
     * @param executionWindow 当前执行窗口
     */
    private void scheduleNextWindowIfNecessary(TimeWindow executionWindow) {
        if (Objects.nonNull(executionWindow) && executionWindow.isLimited()) {
            scheduleNextWindow();
        }
    }

    /**
     * 调度立即执行完成检查。
     */
    private void scheduleImmediateCompletionMonitor() {
        cancelImmediateCompletionMonitor();
                cancelImmediateDispatchScheduled();
        immediateCompletionMonitorFuture = windowTimer.schedule(new Runnable() {
            /** {@inheritDoc} */
            @Override
            public void run() { checkImmediateDispatchCompletion(); }
        }, COMPLETION_CHECK_INTERVAL_SECONDS, TimeUnit.SECONDS);
        LOGGER.debug("已调度立即执行完成检查，{}秒后执行", COMPLETION_CHECK_INTERVAL_SECONDS);
    }

    /**
     * 检查立即执行任务是否可以进入DRAINING。
     */
    private void checkImmediateDispatchCompletion() {
        synchronized (dispatchLifecycleMonitor) {
            if (state != EngineState.RUNNING || Objects.isNull(activeWindow) || activeWindow.isLimited()) {
                return;
            }
            if (!isEngineReady() || Objects.isNull(taskEngine)) {
                LOGGER.warn("立即执行完成检查时引擎未就绪，继续等待");
                scheduleImmediateCompletionMonitor();
                return;
            }
            try {
                // 有可领取或仍在处理的Batch时继续运行；全部收敛后进入统一DRAINING流程。
                if (taskEngine.hasDispatchableTasks() || taskEngine.hasActiveBatches()) {
                    scheduleImmediateCompletionMonitor();
                    return;
                }
            } catch (RuntimeException e) {
                LOGGER.warn("立即执行完成状态检查失败，继续等待下一次检查", e);
                scheduleImmediateCompletionMonitor();
                return;
            }
            LOGGER.info("立即执行任务已无可调度或活跃Batch，进入DRAINING");
            beginDraining();
        }
    }

    /**
     * 计算到下一个 drainTime 的毫秒延迟。
     * <p>
     * 如果当前时间已过了今天的 drainTime，返回 0 表示立即触发。
     */
    private long calculateDelayToDrainTime() {
        LocalTime now = LocalTime.now();
        LocalTime drainTime = activeWindow.getDrainTime();
        long delayMs = Duration.between(now, drainTime).toMillis();
        // 已过了今天的 drainTime，窗口即将结束
        if (delayMs <= 0) {
            return 0;
        }
        return delayMs;
    }

    /**
     * 计算从当前时间到下一个 windowStart 的毫秒延迟。
     * <p>
     * 如果当前时间已过了今天的 windowStart，则计算到明天 windowStart 的延迟。
     */
    private long calculateDelayToNextWindowStart() {
        LocalTime now = LocalTime.now();
        LocalTime start = configuredWindow.getWindowStart();
        long delayMs = Duration.between(now, start).toMillis();
        // 已过了今天的 windowStart，需要等到明天
        if (delayMs <= 0) {
            delayMs += 24 * 60 * 60 * 1000L; // 加 24 小时
        }
        return delayMs;
    }

    /**
     * 判断当前时间是否在窗口范围内。
     */
    private boolean isCurrentlyInWindow() {
        if (Objects.isNull(configuredWindow)) {
            return false;
        }
        LocalTime now = LocalTime.now();
        return !now.isBefore(configuredWindow.getWindowStart()) && now.isBefore(configuredWindow.getWindowEnd());
    }

    /**
     * 判断是否有可执行的任务（委托 TaskEngine）。
     * <p>
     * 供重启恢复判断使用，不直接访问控制账本。
     *
     * @return 是否有可执行任务
     */
    private boolean hasIncompleteTasks() {
        if (Objects.isNull(taskEngine)) {
            return false;
        }
        // 窗口恢复必须包含 VERIFY_DONE/CLEANING 等 Clean-only 中间态，避免误建重复 Task。
        return taskEngine.hasWindowRecoveryWork();
    }

    /**
     * 创建本次窗口转储任务。
     *
     * @return 任务创建结果，保留空范围与真正失败的区别
     */
    private TaskExecuteResult startTask(TimeWindow executionWindow) {
        if (Objects.isNull(windowTaskStarter)) {
            LOGGER.warn("任务启动器未配置，无法为本次调度创建转储任务");
            return TaskExecuteResult.failure(null, null, "任务启动器未配置");
        }
        // 创建任务失败时不启动 dispatch，避免空窗口误报 RUNNING。
        return executionWindow.isUnlimited()
                ? windowTaskStarter.startImmediateTask() : windowTaskStarter.startWindowTask();
    }

    /**
     * 在数据库调优成功后创建本轮任务，并将Starter异常转换为可补偿的失败结果。
     *
     * @param executionWindow 本次执行窗口
     * @return 任务创建结果
     */
    private TaskExecuteResult startTaskAfterPrepare(TimeWindow executionWindow) {
        try {
            return startTask(executionWindow);
        } catch (RuntimeException e) {
            // 调用方会统一恢复数据库调优，避免异常绕过补偿。
            LOGGER.warn("数据库调优后创建窗口任务异常", e);
            return TaskExecuteResult.failure(null, null, e.toString());
        }
    }

    /**
     * 取消 DRAINING 定时 Future。
     */
    private void cancelDrainFuture() {
        if (Objects.nonNull(drainScheduledFuture)) {
            drainScheduledFuture.cancel(false);
            drainScheduledFuture = null;
        }
    }

    /**
     * 取消下一个窗口周期的定时 Future。
     * <p>
     * 手动 stopNow 后需取消已排队的 scheduleNextWindow 定时任务，
     * 否则定时触发时会清除 manualStop 并调用 beginDispatch()，违反 spec 约束。
     */
    private void cancelNextWindowFuture() {
        if (Objects.nonNull(nextWindowScheduledFuture)) {
            nextWindowScheduledFuture.cancel(false);
            nextWindowScheduledFuture = null;
        }
    }

    /**
     * 取消 DRAINING 监控定时任务。
     * <p>
     * 仅在当前周期已经结束或调度器关闭时取消，运行中的 DRAINING 监控负责最终汇总和 Restore。
     */
    private void cancelDrainingMonitor() {
        if (Objects.nonNull(drainingMonitorFuture)) {
            drainingMonitorFuture.cancel(false);
            drainingMonitorFuture = null;
        }
    }

    /**
     * 取消立即执行完成监控。
     */
    private void cancelImmediateCompletionMonitor() {
        if (Objects.nonNull(immediateCompletionMonitorFuture)) {
            immediateCompletionMonitorFuture.cancel(false);
            immediateCompletionMonitorFuture = null;
        }
    }

    /**
     * 启动 DRAINING 监控：单次检查活跃批次，如需要则继续调度下一次检查。
     * <p>
     * 满足 SPEC-4A 场景验证要求："DRAINING 完成后调度下个窗口：无活跃批次时进入 IDLE，调度下一个 windowStart"。
     * 使用条件递归而非固定轮询，避免资源浪费。
     */
    private void scheduleDrainingMonitor() {
        if (Objects.isNull(windowTimer)) {
            LOGGER.warn("窗口定时器为 null，无法启动 DRAINING 监控");
            return;
        }
        // 单次调度，延迟 5 秒执行检查
        drainingMonitorFuture = windowTimer.schedule(new Runnable() {
            @Override
            public void run() {
                checkDrainingCompletion();
            }
        }, 5, TimeUnit.SECONDS);
        LOGGER.info("已调度 DRAINING 监控检查，5 秒后执行");
    }

    /**
     * 检查 DRAINING 完成状态：当无活跃批次时异步提交 Restore 并完成当前调度周期。
     * <p>
     * 满足 SPEC-4A 场景验证："DRAINING 完成后调度下个窗口：无活跃批次时进入 IDLE，调度下一个 windowStart"。
     * 如仍在 DRAINING 状态且有活跃批次，继续调度下一次检查。
     */
    private void checkDrainingCompletion() {
        synchronized (dispatchLifecycleMonitor) {
            // 只在 DRAINING 状态下检查
            if (state != EngineState.DRAINING) {
                LOGGER.debug("不在 DRAINING 状态，跳过完成检查");
                return;
            }
            if (quiescenceInProgress && taskEngine != null && !taskEngine.isDispatchStopped()) {
                scheduleDrainingMonitor();
                return;
            }
            if (!isEngineReady()) {
                lastDispatchStartFailure = DispatchStartFailure.REJECTED;
                LOGGER.info("数据转储引擎未就绪，跳过 DRAINING 活跃批次检查");
                state = EngineState.IDLE;
                scheduleNextWindow();
                return;
            }
            if (Objects.isNull(taskEngine)) {
                lastDispatchStartFailure = DispatchStartFailure.REJECTED;
                LOGGER.warn("DRAINING 阶段任务引擎未配置，保持 DRAINING 等待恢复");
                scheduleDrainingMonitor();
                return;
            }

            try {
                // DRAINING 只停止新 Sync 领取，TaskEngine 必须继续从数据库动态补领 Scheduled Clean。
                if (!taskEngine.continueCleanDuringDraining()) {
                    LOGGER.warn("DRAINING 阶段推进 Clean 完成任务汇总失败，保持 DRAINING 等待重试");
                    scheduleDrainingMonitor();
                    return;
                }
                // Clean 推进后再检查是否仍有活跃批次。
                if (taskEngine.hasActiveBatches()) {
                    LOGGER.debug("DRAINING 阶段仍有活跃批次，5 秒后再次检查");
                    scheduleDrainingMonitor();
                    return;
                }

                // 调度循环已经停止，必须在恢复数据库调优前消费最后一批Clean完成通知并推进Task终态。
                if (!taskEngine.summarizeCompletedCleanTasks()) {
                    LOGGER.warn("DRAINING 阶段汇总 Clean 完成任务失败，保持 DRAINING 等待重试");
                    scheduleDrainingMonitor();
                    return;
                }
            } catch (RuntimeException e) {
                lastDispatchStartFailure = DispatchStartFailure.LEDGER_QUERY_FAILED;
                // 推进、活跃检查和最终汇总任一步骤失败都必须重新安排监控，避免定时线程退出后永久 DRAINING。
                LOGGER.warn("DRAINING 阶段账本检查失败，保持 DRAINING 等待重试", e);
                scheduleDrainingMonitor();
                return;
            }

            // Restore 仅提交一次并在后台执行，不再占用任务窗口的完成关键路径。
            databaseDispatchLifecycle.onCleanDone();

            TimeWindow completedWindow = activeWindow;
            long completedStartTimeMillis = dispatchStartTimeMillis;
            boolean taskConverged = isTaskConverged();
            // 无活跃批次且数据库调优恢复已提交，完成当前统一调度周期。
            LOGGER.info("DRAINING阶段无活跃批次且数据库调优恢复已异步提交，活动窗口={}，taskConverged={}",
                    completedWindow, taskConverged);
            state = EngineState.IDLE;
            activeWindow = null;
            dispatchStartTimeMillis = 0L;
            notifyDispatchCompleted(completedStartTimeMillis, System.currentTimeMillis(), taskConverged);
            scheduleNextWindowIfNecessary(completedWindow);
        }
    }

    /**
     * 通知调度周期完成。
     *
     * @param startTimeMillis 周期开始时间
     * @param endTimeMillis 周期结束时间
     */
    private void notifyDispatchCompleted(long startTimeMillis, long endTimeMillis, boolean taskConverged) {
        if (Objects.isNull(dispatchCompletionListener) || startTimeMillis <= 0L) {
            return;
        }
        try {
            dispatchCompletionListener.onCompleted(startTimeMillis, endTimeMillis, taskConverged);
        } catch (RuntimeException e) {
            // 审计等外围监听失败不能回退已经提交的数据库调优恢复和状态机收敛。
            LOGGER.warn("调度周期完成监听执行失败", e);
        }
    }

    /**
     * 判断当前Task是否已经收敛。
     * <p>
     * 有限窗口可能在Task未完成时结束，此时仍有READY或可重试Batch；无限窗口只会在Task收敛后结束。
     *
     * @return true表示不存在可继续调度的Task
     */
    private boolean isTaskConverged() {
        if (Objects.isNull(taskEngine)) {
            return false;
        }
        try {
            return !taskEngine.hasDispatchableTasks();
        } catch (RuntimeException e) {
            LOGGER.warn("判断Task是否收敛失败，本次不记录Task完成审计", e);
            return false;
        }
    }

    /** 调度启动失败原因。 */
    public enum DispatchStartFailure {
        /** 最近一次启动成功或尚未启动。 */
        NONE,
        /** 状态、窗口或依赖不满足。 */
        REJECTED,
        /** 控制账本查询失败。 */
        LEDGER_QUERY_FAILED,
        /** 数据库调优应用失败。 */
        DATABASE_TUNING_PREPARE_FAILED,
        /** Task创建失败但数据库调优补偿成功。 */
        TASK_CREATION_FAILED,
        /** 后台Dispatch启动失败但数据库调优补偿成功。 */
        DISPATCH_START_FAILED,
        /** Task创建失败且数据库调优补偿失败。 */
        DATABASE_TUNING_RESTORE_COMPENSATION_FAILED
    }

    /**
     * 判断引擎是否已经就绪。
     *
     * @return true 表示可以访问控制账本并启动调度
     */
    private boolean isEngineReady() {
        return Objects.isNull(databaseRuntime) || databaseRuntime.getStatus().isReady();
    }

}
