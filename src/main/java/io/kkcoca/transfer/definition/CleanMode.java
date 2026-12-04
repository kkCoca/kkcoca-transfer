package io.kkcoca.transfer.definition;

/**
 * 数据转储对象清理模式，控制对象在批次线程或独立调度器中执行清理。
 *
 * @author by AI.Coding
 * @date 2026-07-11
 */
public enum CleanMode {
    /** 在 Sync/Verify 主流程中立即清理。 */
    INLINE,
    /** 由 TaskEngine 提交到 ItemCleanExecutor 按表并发约束清理。 */
    TABLE_SCHEDULED
}
