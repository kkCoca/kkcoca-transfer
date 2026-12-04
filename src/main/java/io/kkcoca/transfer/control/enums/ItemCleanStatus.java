package io.kkcoca.transfer.control.enums;

/**
 * 数据转储对象清理状态。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public enum ItemCleanStatus {
    /** 对象尚未执行清理。 */
    NOT_CLEANED,
    /** 对象清理完成。 */
    CLEANED,
    /** 对象清理失败。 */
    FAILED,
    /** 对象清理被跳过。 */
    SKIPPED
}
