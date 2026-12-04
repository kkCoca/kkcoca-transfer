package io.kkcoca.transfer.control.enums;

/**
 * 数据转储控制模型失败阶段。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public enum FailStage {
    /** 任务创建阶段失败。 */
    TASK_CREATE,
    /** 批次创建阶段失败。 */
    BATCH_CREATE,
    /** 同步阶段失败。 */
    SYNC,
    /** 校验阶段失败。 */
    VERIFY,
    /** 清理阶段失败。 */
    CLEAN,
    /** 批次主流程内清理阶段失败。 */
    INLINE_CLEAN,
    /** 状态更新阶段失败。 */
    STATUS_UPDATE
}
