package io.kkcoca.transfer.stage.clean;

/**
 * Clean 异步提交结果，调用方据此决定是否重试或闭环失败。
 *
 * @author by AI.Coding
 */
public final class CleanSubmitResult {
    private final CleanSubmitStatus status;
    private final ItemCleanAttempt attempt;

    /** 创建异步提交结果。 */
    private CleanSubmitResult(CleanSubmitStatus status, ItemCleanAttempt attempt) {
        this.status = status;
        this.attempt = attempt;
    }

    /** 按状态和执行记录创建提交结果。 */
    public static CleanSubmitResult of(CleanSubmitStatus status, ItemCleanAttempt attempt) {
        return new CleanSubmitResult(status, attempt);
    }
    /** 获取提交状态。 */
    public CleanSubmitStatus getStatus() { return status; }
    /** 获取对应执行记录。 */
    public ItemCleanAttempt getAttempt() { return attempt; }
}
