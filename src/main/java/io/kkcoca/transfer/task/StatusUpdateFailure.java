package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.enums.BatchStatus;
import org.springframework.util.StringUtils;

import java.util.Objects;

/**
 * 批次状态推进失败的稳定编码与解析入口。
 *
 * @author by AI.Coding
 * @date 2026-08-26
 */
final class StatusUpdateFailure {

    /** 稳定编码前缀。 */
    private static final String PREFIX = "[STATUS_UPDATE:";
    /** 稳定编码后缀。 */
    private static final String SUFFIX = "]";

    /** 工具类禁止实例化。 */
    private StatusUpdateFailure() {
    }

    /**
     * 生成带目标状态的稳定失败原因。
     *
     * @param targetStatus 状态推进目标
     * @param detail 失败详情
     * @return 稳定失败原因
     */
    public static String encode(BatchStatus targetStatus, String detail) {
        if (Objects.isNull(targetStatus)) {
            throw new IllegalArgumentException("状态推进目标不能为空");
        }
        return PREFIX + targetStatus.name() + SUFFIX
                + (StringUtils.hasText(detail) ? " " + detail : "");
    }

    /**
     * 从稳定失败原因中解析状态推进目标。
     *
     * @param failReason 失败原因
     * @return 目标状态，格式无效时返回 null
     */
    public static BatchStatus parseTarget(String failReason) {
        if (!StringUtils.hasText(failReason) || !failReason.startsWith(PREFIX)) {
            return null;
        }
        int suffixIndex = failReason.indexOf(SUFFIX, PREFIX.length());
        if (suffixIndex < 0) {
            return null;
        }
        String target = failReason.substring(PREFIX.length(), suffixIndex);
        try {
            return BatchStatus.valueOf(target);
        } catch (IllegalArgumentException e) {
            // 非法目标不回退自然语言解析，避免错误恢复到不确定断点。
            return null;
        }
    }

    /**
     * 根据状态推进目标解析最近成功断点。
     *
     * @param failReason 失败原因
     * @return 恢复状态，无法确认时返回 null
     */
    public static BatchStatus resolveResumeStatus(String failReason) {
        BatchStatus targetStatus = parseTarget(failReason);
        if (BatchStatus.SYNC_DONE.equals(targetStatus)) {
            return BatchStatus.RUNNING;
        }
        if (BatchStatus.VERIFY_DONE.equals(targetStatus)) {
            return BatchStatus.SYNC_DONE;
        }
        if (BatchStatus.CLEAN_DONE.equals(targetStatus)) {
            return BatchStatus.CLEANING;
        }
        if (BatchStatus.DONE.equals(targetStatus)) {
            return BatchStatus.CLEAN_DONE;
        }
        return null;
    }
}
