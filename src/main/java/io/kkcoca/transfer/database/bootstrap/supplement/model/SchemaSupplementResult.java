package io.kkcoca.transfer.database.bootstrap.supplement.model;

import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 结构补齐执行结果，供 Bootstrap 判断是否允许进入 ready 状态。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class SchemaSupplementResult {

    /** 是否补齐成功。 */
    private final boolean success;

    /** 已执行 DDL 数量。 */
    private final int executedCount;

    /** 已跳过差异数量。 */
    private final int skippedCount;

    /** 错误信息。 */
    private final String errorMessage;

    /** 非阻断危险差异明细。 */
    private final List<String> unsafeDetails;

    /**
     * 创建补齐执行结果。
     *
     * @param success 是否补齐成功
     * @param executedCount 已执行 DDL 数量
     * @param skippedCount 已跳过差异数量
     * @param errorMessage 错误信息
     * @param unsafeDetails 非阻断危险差异明细
     */
    public SchemaSupplementResult(boolean success, int executedCount, int skippedCount, String errorMessage,
            List<String> unsafeDetails) {
        this.success = success;
        this.executedCount = executedCount;
        this.skippedCount = skippedCount;
        this.errorMessage = errorMessage;
        this.unsafeDetails = CollectionUtils.isEmpty(unsafeDetails)
                ? new ArrayList<String>() : new ArrayList<String>(unsafeDetails);
    }

    /**
     * 创建成功结果。
     *
     * @param executedCount 已执行 DDL 数量
     * @param skippedCount 已跳过差异数量
     * @param unsafeDetails 非阻断危险差异明细
     * @return 成功结果
     */
    public static SchemaSupplementResult success(int executedCount, int skippedCount, List<String> unsafeDetails) {
        return new SchemaSupplementResult(true, executedCount, skippedCount, null, unsafeDetails);
    }

    /**
     * 创建失败结果。
     *
     * @param errorMessage 错误信息
     * @param unsafeDetails 危险差异明细
     * @return 失败结果
     */
    public static SchemaSupplementResult failure(String errorMessage, List<String> unsafeDetails) {
        return new SchemaSupplementResult(false, 0, 0, errorMessage, unsafeDetails);
    }

    /**
     * 判断补齐是否成功。
     *
     * @return true 表示成功
     */
    public boolean isSuccess() {
        return success;
    }

    /**
     * 获取已执行 DDL 数量。
     *
     * @return 已执行 DDL 数量
     */
    public int getExecutedCount() {
        return executedCount;
    }

    /**
     * 获取已跳过差异数量。
     *
     * @return 已跳过差异数量
     */
    public int getSkippedCount() {
        return skippedCount;
    }

    /**
     * 获取错误信息。
     *
     * @return 错误信息
     */
    public String getErrorMessage() {
        return errorMessage;
    }

    /**
     * 获取非阻断危险差异明细。
     *
     * @return 只读危险差异明细
     */
    public List<String> getUnsafeDetails() {
        return Collections.unmodifiableList(unsafeDetails);
    }
}
