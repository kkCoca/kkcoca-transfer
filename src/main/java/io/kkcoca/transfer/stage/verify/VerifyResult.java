package io.kkcoca.transfer.stage.verify;

import org.springframework.util.StringUtils;

/**
 * 数据转储默认 Verify 结果，表达 batch 状态桥接是否通过。
 *
 * @author by AI.Coding
 * @date 2026-05-27
 */
public class VerifyResult {

    /** 失败原因。 */
    private final String failReason;

    /**
     * 创建默认 Verify 结果。
     *
     * @param failReason 失败原因
     */
    private VerifyResult(String failReason) {
        this.failReason = failReason;
    }

    /**
     * 创建成功结果。
     *
     * @return 成功结果
     */
    public static VerifyResult success() {
        return new VerifyResult(null);
    }

    /**
     * 创建失败结果。
     *
     * @param failReason 失败原因
     * @return 失败结果
     */
    public static VerifyResult failure(String failReason) {
        return new VerifyResult(failReason);
    }

    /**
     * 判断是否失败。
     *
     * @return 是否失败
     */
    public boolean hasFailure() {
        return StringUtils.hasText(failReason);
    }

    /**
     * 获取失败原因。
     *
     * @return 失败原因
     */
    public String getFailReason() {
        return failReason;
    }
}
