package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import org.springframework.util.StringUtils;

/**
 * 数据转储对象清理结果，表达单 item 清理状态和数量。
 *
 * @author by AI.Coding
 * @date 2026-05-26
 */
public class ObjectCleanResult {

    /** 清理状态。 */
    private final ItemCleanStatus cleanStatus;
    /** 清理数量。 */
    private final int cleanCount;
    /** 失败原因。 */
    private final String failReason;
    /** 是否属于可以在事务回滚后安全重试的瞬时数据库失败。 */
    private final boolean retryable;

    /**
     * 创建清理结果。
     *
     * @param cleanStatus 清理状态
     * @param cleanCount 清理数量
     * @param failReason 失败原因
     */
    private ObjectCleanResult(ItemCleanStatus cleanStatus, int cleanCount, String failReason,
            boolean retryable) {
        this.cleanStatus = cleanStatus;
        this.cleanCount = cleanCount;
        this.failReason = failReason;
        this.retryable = retryable;
    }

    /**
     * 创建已清理结果。
     *
     * @param cleanCount 清理数量
     * @return 已清理结果
     */
    public static ObjectCleanResult cleaned(int cleanCount) {
        return new ObjectCleanResult(ItemCleanStatus.CLEANED, cleanCount, null, false);
    }

    /**
     * 创建跳过结果。
     *
     * @return 跳过结果
     */
    public static ObjectCleanResult skipped() {
        return new ObjectCleanResult(ItemCleanStatus.SKIPPED, 0, null, false);
    }

    /**
     * 创建失败结果。
     *
     * @param failReason 失败原因
     * @return 失败结果
     */
    public static ObjectCleanResult failed(String failReason) {
        return new ObjectCleanResult(ItemCleanStatus.FAILED, 0, failReason, false);
    }

    /**
     * 创建可在当前分段事务回滚后重试的数据库失败结果。
     *
     * @param failReason 失败原因
     * @return 可重试失败结果
     */
    public static ObjectCleanResult retryableFailure(String failReason) {
        return new ObjectCleanResult(ItemCleanStatus.FAILED, 0, failReason, true);
    }

    /**
     * 判断是否失败。
     *
     * @return 是否失败
     */
    public boolean hasFailure() {
        return ItemCleanStatus.FAILED.equals(cleanStatus) || StringUtils.hasText(failReason);
    }

    /** 获取清理状态。 */
    public ItemCleanStatus getCleanStatus() { return cleanStatus; }
    /** 获取清理数量。 */
    public int getCleanCount() { return cleanCount; }
    /** 获取失败原因。 */
    public String getFailReason() { return failReason; }
    /** 是否可以在事务回滚后安全重试。 */
    public boolean isRetryable() { return retryable; }
}
