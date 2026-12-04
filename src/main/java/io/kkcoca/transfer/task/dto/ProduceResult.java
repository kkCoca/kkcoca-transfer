package io.kkcoca.transfer.task.dto;

import org.springframework.util.StringUtils;

/**
 * 数据转储批次生产结果。
 *
 * @author by AI.Coding
 * @date 2026-05-07
 */
public class ProduceResult {

    /** 任务 ID。 */
    private Long taskId;
    /** 实际批次大小。 */
    private int batchSize;
    /** 根对象数量。 */
    private int rootCount;
    /** 批次数量。 */
    private int batchCount;
    /** 失败原因。 */
    private String failReason;

    /**
     * 创建成功结果。
     *
     * @param taskId 任务 ID
     * @param batchSize 实际批次大小
     * @param rootCount 根对象数量
     * @param batchCount 批次数量
     * @return 批次生产结果
     */
    public static ProduceResult success(Long taskId, int batchSize, int rootCount, int batchCount) {
        ProduceResult result = new ProduceResult();
        result.setTaskId(taskId);
        result.setBatchSize(batchSize);
        result.setRootCount(rootCount);
        result.setBatchCount(batchCount);
        return result;
    }

    /**
     * 创建失败结果。
     *
     * @param failReason 失败原因
     * @return 批次生产结果
     */
    public static ProduceResult failure(String failReason) {
        return failure(null, failReason);
    }

    /**
     * 创建失败结果。
     *
     * @param taskId 任务 ID
     * @param failReason 失败原因
     * @return 批次生产结果
     */
    public static ProduceResult failure(Long taskId, String failReason) {
        ProduceResult result = new ProduceResult();
        result.setTaskId(taskId);
        result.setFailReason(failReason);
        return result;
    }

    /**
     * 判断是否失败。
     *
     * @return 是否失败
     */
    public boolean hasFailure() { return StringUtils.hasText(failReason); }

    /**
     * 获取任务 ID。
     *
     * @return 任务 ID
     */
    public Long getTaskId() { return taskId; }

    /**
     * 设置任务 ID。
     *
     * @param taskId 任务 ID
     */
    public void setTaskId(Long taskId) { this.taskId = taskId; }

    /**
     * 获取实际批次大小。
     *
     * @return 实际批次大小
     */
    public int getBatchSize() { return batchSize; }

    /**
     * 设置实际批次大小。
     *
     * @param batchSize 实际批次大小
     */
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }

    /**
     * 获取根对象数量。
     *
     * @return 根对象数量
     */
    public int getRootCount() { return rootCount; }

    /**
     * 设置根对象数量。
     *
     * @param rootCount 根对象数量
     */
    public void setRootCount(int rootCount) { this.rootCount = rootCount; }

    /**
     * 获取批次数量。
     *
     * @return 批次数量
     */
    public int getBatchCount() { return batchCount; }

    /**
     * 设置批次数量。
     *
     * @param batchCount 批次数量
     */
    public void setBatchCount(int batchCount) { this.batchCount = batchCount; }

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
