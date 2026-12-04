package io.kkcoca.transfer.stage.sync;

import org.springframework.util.StringUtils;

/**
 * 数据转储同步写入结果，仅表达写入状态和数量。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncWriteResult {

    /** 写入数量。 */
    private int writeCount;
    /** 失败原因。 */
    private String failReason;

    /**
     * 创建写入成功结果。
     *
     * @param writeCount 写入数量
     * @return 写入结果
     */
    public static SyncWriteResult success(int writeCount) {
        SyncWriteResult result = new SyncWriteResult();
        result.writeCount = writeCount;
        return result;
    }

    /**
     * 创建写入失败结果。
     *
     * @param writeCount 已写入数量
     * @param failReason 失败原因
     * @return 写入结果
     */
    public static SyncWriteResult failure(int writeCount, String failReason) {
        SyncWriteResult result = new SyncWriteResult();
        result.writeCount = writeCount;
        result.failReason = failReason;
        return result;
    }

    /**
     * 判断写入是否失败。
     *
     * @return true 表示写入失败
     */
    public boolean hasFailure() { return StringUtils.hasText(failReason); }

    /**
     * 获取写入数量。
     *
     * @return 写入数量
     */
    public int getWriteCount() { return writeCount; }

    /**
     * 设置写入数量。
     *
     * @param writeCount 写入数量
     */
    public void setWriteCount(int writeCount) { this.writeCount = writeCount; }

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
