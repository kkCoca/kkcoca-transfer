package io.kkcoca.transfer.control.enums;

/**
 * 数据转储任务控制状态。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public enum TaskStatus {
    /** 任务记录已创建，批次尚未生成。 */
    INIT,
    /** 任务可进入后续执行。 */
    READY,
    /** 任务执行中。 */
    RUNNING,
    /** 部分批次失败。 */
    PARTIAL_FAILED,
    /** 任务完成。 */
    DONE,
    /** 任务失败。 */
    FAILED,
    /** 任务停止。 */
    STOPPED
}
