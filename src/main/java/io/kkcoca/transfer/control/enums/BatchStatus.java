package io.kkcoca.transfer.control.enums;

/**
 * 数据转储批次控制状态。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public enum BatchStatus {
    /** 批次待执行。 */
    READY,
    /** 批次执行中。 */
    RUNNING,
    /** 同步阶段完成。 */
    SYNC_DONE,
    /** 校验阶段完成。 */
    VERIFY_DONE,
    /** 清理阶段执行中。 */
    CLEANING,
    /** 清理阶段完成。 */
    CLEAN_DONE,
    /** 批次完成。 */
    DONE,
    /** 批次失败。 */
    FAILED
}
