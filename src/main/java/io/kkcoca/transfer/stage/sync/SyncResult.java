package io.kkcoca.transfer.stage.sync;

import org.springframework.util.StringUtils;

/**
 * 数据转储同步结果，只表达当前 Sync 的处理状态。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncResult {

    /** 是否同步成功。 */
    private boolean success;
    /** 当前同步对象类型。 */
    private String objectType;
    /** 失败原因。 */
    private String failReason;

    /**
     * 创建成功同步结果。
     *
     * @param objectType 当前同步对象类型
     * @return 同步结果
     */
    public static SyncResult success(String objectType) {
        SyncResult result = new SyncResult();
        result.success = true;
        result.objectType = objectType;
        return result;
    }

    /**
     * 创建失败同步结果。
     *
     * @param objectType 当前同步对象类型
     * @param failReason 失败原因
     * @return 同步结果
     */
    public static SyncResult failure(String objectType, String failReason) {
        SyncResult result = new SyncResult();
        result.success = false;
        result.objectType = objectType;
        result.failReason = failReason;
        return result;
    }

    /**
     * 判断同步是否失败。
     *
     * @return true 表示同步失败
     */
    public boolean hasFailure() { return !success || StringUtils.hasText(failReason); }

    /**
     * 判断同步是否成功。
     *
     * @return true 表示同步成功
     */
    public boolean isSuccess() { return success; }

    /**
     * 设置同步是否成功。
     *
     * @param success 是否同步成功
     */
    public void setSuccess(boolean success) { this.success = success; }

    /**
     * 获取当前同步对象类型。
     *
     * @return 当前同步对象类型
     */
    public String getObjectType() { return objectType; }

    /**
     * 设置当前同步对象类型。
     *
     * @param objectType 当前同步对象类型
     */
    public void setObjectType(String objectType) { this.objectType = objectType; }

    /**
     * 获取失败原因。
     *
     * @return 失败原因
     */
    public String getFailReason() { return failReason; }

    /**
     * 设置失败原因。
     *
     * @param failReason 失败原因
     */
    public void setFailReason(String failReason) { this.failReason = failReason; }
}
