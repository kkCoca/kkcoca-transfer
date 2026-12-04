package io.kkcoca.transfer.database.tuning;

/**
 * 驱动源库、目标库临时调优恢复的调度事实。
 * <p>
 * 事件只描述已经发生的生命周期节点，不承载恢复实现。各数据库调优策略根据事件判断
 * 当前是否具备安全恢复条件，{@link DatabaseTuningCoordinator} 负责选择源库、目标库的
 * 执行范围和顺序。
 */
public enum DatabaseDispatchEvent {
    /**
     * 数据库连接切换前恢复上一环境遗留的临时调优；恢复失败时必须阻止连接切换。
     */
    ENVIRONMENT_SWITCH,

    /**
     * 数据库调优已应用，但 Task 创建或后台 Dispatch 启动失败；必须在连接回滚前同步补偿。
     */
    TASK_START_FAILED,

    /**
     * Sync 与 Verify 已结束、目标库不再写入；允许提前异步恢复目标库调优，源库调优继续保留到 Clean 完成。
     */
    SYNC_DONE,

    /**
     * 源库 Clean 已完成；恢复源库调优，并兜底恢复尚未完成的目标库调优。
     */
    CLEAN_DONE,

    /**
     * 服务关闭前 Sync、Clean 均已收敛；允许安全恢复源库和目标库调优。
     */
    SHUTDOWN_SAFE,

    /**
     * 服务关闭时仍有活跃工作；调优实现只能执行不会与存活线程冲突的动作，目标库禁止执行 DDL 恢复。
     */
    SHUTDOWN_UNSAFE
}
