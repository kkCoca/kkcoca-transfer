package io.kkcoca.transfer.control.enums;

/**
 * 目标库索引控制记录状态。
 *
 * @author by AI.Coding
 * @date 2026-07-08
 */
public enum IndexControlStatus {
    /** 控制记录已创建，尚未完成删除。 */
    PREPARED,
    /** 控制记录内索引已从目标库删除。 */
    DROPPED,
    /** 索引已恢复完成。 */
    RESTORED,
    /** prepare 阶段失败。 */
    FAILED,
    /** restore 阶段失败，后续 prepare 必须先恢复。 */
    RESTORE_FAILED
}
