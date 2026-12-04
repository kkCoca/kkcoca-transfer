package io.kkcoca.transfer;

import io.kkcoca.transfer.window.TimeWindow;

import java.util.function.Supplier;

/**
 * 转储调度与窗口控制接口，Application 层通过此接口管理调度生命周期。
 * <p>
 * 实现类为 {@link io.kkcoca.transfer.task.TaskWindowScheduler}。
 *
 * @author by AI.Coding
 * @date 2026-09-11
 */
public interface TransferScheduler {

    /**
     * 零延迟调度 beginDispatch 到 windowTimer，使立即执行与定时窗口执行路径统一。
     *
     * @return true 表示已成功注册立即执行调度
     */
    boolean scheduleImmediateDispatch();

    /**
     * 同步触发统一调度流程（测试和恢复场景使用）。
     *
     * @return true 表示任务已进入后台调度
     */
    boolean beginImmediateDispatch();

    /**
     * 启动时恢复控制账本中的未完成任务。
     *
     * @return true 表示已经启动恢复调度
     */
    boolean resumeIncompleteTasks();

    /**
     * 立即停止当前调度，不等待活跃批次完成。
     */
    void stopNow();

    /**
     * 停止调度并等待活跃批次收敛。
     *
     * @param timeoutMillis 超时毫秒数
     * @return true 表示已收敛
     */
    boolean stopAndAwaitQuiescence(long timeoutMillis);

    /**
     * 关闭调度器，释放定时器资源。
     */
    void shutdown();

    /**
     * 查询引擎当前状态。
     *
     * @return 引擎状态
     */
    EngineState getState();

    /**
     * 查询最近一次调度是否为立即执行。
     *
     * @return true 表示最近一次为立即执行
     */
    boolean isImmediateDispatch();

    /**
     * 查询数据库调优恢复是否正在异步执行。
     *
     * @return true 表示恢复正在运行
     */
    boolean isDatabaseTuningRestoreRunning();

    /**
     * 查询指定窗口配置与当前配置是否一致。
     *
     * @param config 窗口配置
     * @return true 表示一致
     */
    boolean isWindowConfigured(TimeWindow config);

    /**
     * 初始化定时执行窗口。
     *
     * @param config 窗口配置
     */
    void initWindow(TimeWindow config);

    /**
     * 清除窗口配置，调度器不再自动调度。
     */
    void clearWindowConfig();

    /**
     * 设置窗口任务启动器。
     *
     * @param windowTaskStarter 启动器
     */
    void setWindowTaskStarter(WindowTaskStarter windowTaskStarter);

    /**
     * 设置调度周期完成监听器。
     *
     * @param dispatchCompletionListener 监听器
     */
    void setDispatchCompletionListener(DispatchCompletionListener dispatchCompletionListener);

    /**
     * 在调度启动排他锁保护下执行操作。
     *
     * @param action 要执行的操作
     * @param <T> 返回类型
     * @return 操作返回值
     */
    <T> T executeWithDispatchStartBlocked(Supplier<T> action);
}
