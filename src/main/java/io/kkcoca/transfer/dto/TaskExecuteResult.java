package io.kkcoca.transfer.dto;

import io.kkcoca.transfer.control.enums.TaskStatus;
import org.springframework.util.StringUtils;

/**
 * 数据转储任务执行结果。
 *
 * @author by AI.Coding
 * @date 2026-05-14
 */
public class TaskExecuteResult {

    /** 任务 ID。 */
    private Long taskId;
    /** 执行节点标识。 */
    private String workerId;
    /** 总批次数。 */
    private int totalBatchCount;
    /** 成功批次数。 */
    private int successBatchCount;
    /** 失败批次数。 */
    private int failedBatchCount;
    /** 未完成批次数。 */
    private int unfinishedBatchCount;
    /** 任务状态。 */
    private TaskStatus taskStatus;
    /** 是否执行成功。 */
    private boolean success;
    /** 失败原因。 */
    private String failReason;
    /** Sync/Verify 阶段耗时，包含任务和批次创建。 */
    private long syncVerifyMillis;
    /** Sync/Verify 完成后等待异步 Clean 收尾的耗时。 */
    private long cleanWaitMillis;

    /**
     * 创建成功结果。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param totalBatchCount 总批次数
     * @param successBatchCount 成功批次数
     * @param failedBatchCount 失败批次数
     * @param taskStatus 任务状态
     * @return 任务执行结果
     */
    public static TaskExecuteResult success(Long taskId, String workerId, int totalBatchCount,
            int successBatchCount, int failedBatchCount, TaskStatus taskStatus) {
        return success(taskId, workerId, totalBatchCount, successBatchCount, failedBatchCount,
                Math.max(totalBatchCount - successBatchCount - failedBatchCount, 0), taskStatus);
    }

    /**
     * 创建成功结果。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param totalBatchCount 总批次数
     * @param successBatchCount 成功批次数
     * @param failedBatchCount 失败批次数
     * @param unfinishedBatchCount 未完成批次数
     * @param taskStatus 任务状态
     * @return 任务执行结果
     */
    public static TaskExecuteResult success(Long taskId, String workerId, int totalBatchCount,
            int successBatchCount, int failedBatchCount, int unfinishedBatchCount, TaskStatus taskStatus) {
        TaskExecuteResult result = new TaskExecuteResult();
        result.setTaskId(taskId);
        result.setWorkerId(workerId);
        result.setTotalBatchCount(totalBatchCount);
        result.setSuccessBatchCount(successBatchCount);
        result.setFailedBatchCount(failedBatchCount);
        result.setUnfinishedBatchCount(unfinishedBatchCount);
        result.setTaskStatus(taskStatus);
        result.setSuccess(true);
        return result;
    }

    /**
     * 创建失败结果。
     *
     * @param taskId 任务 ID
     * @param workerId 执行节点标识
     * @param failReason 失败原因
     * @return 任务执行结果
     */
    public static TaskExecuteResult failure(Long taskId, String workerId, String failReason) {
        TaskExecuteResult result = new TaskExecuteResult();
        result.setTaskId(taskId);
        result.setWorkerId(workerId);
        result.setFailReason(failReason);
        result.setSuccess(false);
        return result;
    }

    /**
     * 判断是否失败。
     *
     * @return 是否失败
     */
    public boolean hasFailure() { return StringUtils.hasText(failReason); }

    /** 范围查询成功但无根对象，账本已正常完成；不同于创建失败或尚未生产批次。 */
    public boolean isEmptyTask() {
        return success && !hasFailure() && taskId != null && TaskStatus.DONE == taskStatus
                && totalBatchCount == 0;
    }

    /** 获取任务 ID。 */
    public Long getTaskId() { return taskId; }
    /** 设置任务 ID。 */
    public void setTaskId(Long taskId) { this.taskId = taskId; }
    /** 获取执行节点标识。 */
    public String getWorkerId() { return workerId; }
    /** 设置执行节点标识。 */
    public void setWorkerId(String workerId) { this.workerId = workerId; }
    /** 获取总批次数。 */
    public int getTotalBatchCount() { return totalBatchCount; }
    /** 设置总批次数。 */
    public void setTotalBatchCount(int totalBatchCount) { this.totalBatchCount = totalBatchCount; }
    /** 获取成功批次数。 */
    public int getSuccessBatchCount() { return successBatchCount; }
    /** 设置成功批次数。 */
    public void setSuccessBatchCount(int successBatchCount) { this.successBatchCount = successBatchCount; }
    /** 获取失败批次数。 */
    public int getFailedBatchCount() { return failedBatchCount; }
    /** 设置失败批次数。 */
    public void setFailedBatchCount(int failedBatchCount) { this.failedBatchCount = failedBatchCount; }
    /** 获取未完成批次数。 */
    public int getUnfinishedBatchCount() { return unfinishedBatchCount; }
    /** 设置未完成批次数。 */
    public void setUnfinishedBatchCount(int unfinishedBatchCount) { this.unfinishedBatchCount = unfinishedBatchCount; }
    /** 获取任务状态。 */
    public TaskStatus getTaskStatus() { return taskStatus; }
    /** 设置任务状态。 */
    public void setTaskStatus(TaskStatus taskStatus) { this.taskStatus = taskStatus; }
    /** 判断是否执行成功。 */
    public boolean isSuccess() { return success; }
    /** 设置是否执行成功。 */
    public void setSuccess(boolean success) { this.success = success; }
    /** 获取失败原因。 */
    public String getFailReason() { return failReason; }
    /** 设置失败原因。 */
    public void setFailReason(String failReason) { this.failReason = failReason; }
    /** 获取 Sync/Verify 阶段耗时。 */
    public long getSyncVerifyMillis() { return syncVerifyMillis; }
    /** 设置 Sync/Verify 阶段耗时。 */
    public void setSyncVerifyMillis(long syncVerifyMillis) { this.syncVerifyMillis = syncVerifyMillis; }
    /** 获取异步 Clean 收尾等待耗时。 */
    public long getCleanWaitMillis() { return cleanWaitMillis; }
    /** 设置异步 Clean 收尾等待耗时。 */
    public void setCleanWaitMillis(long cleanWaitMillis) { this.cleanWaitMillis = cleanWaitMillis; }
}
