package io.kkcoca.transfer.control.service;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemSyncStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.enums.TaskStatus;

import java.sql.Timestamp;
import java.util.List;

/**
 * 数据转储控制账本服务。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public interface ControlService {

    /**
     * 创建任务控制记录。
     *
     * @param task 任务控制记录
     * @return 任务 ID
     */
    Long createTask(TaskControl task);

    /**
     * 创建批次控制记录。
     *
     * @param batch 批次控制记录
     * @return 批次 ID
     */
    Long createBatch(BatchControl batch);

    /**
     * 创建对象明细控制记录。
     *
     * @param item 对象明细控制记录
     * @return 对象明细 ID
     */
    Long createItem(ItemControl item);

    /**
     * 条件更新任务状态。
     *
     * @param taskId 任务 ID
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    boolean updateTaskStatus(Long taskId, TaskStatus fromStatus, TaskStatus toStatus, String failReason);

    /**
     * 更新任务总批次数。
     *
     * @param taskId 任务 ID
     * @param totalBatchCount 总批次数
     * @return 是否更新成功
     */
    boolean updateTaskTotalBatchCount(Long taskId, int totalBatchCount);

    /**
     * 递增任务成功批次数。
     *
     * @param taskId 任务 ID
     * @param count 递增数量
     * @return 是否更新成功
     */
    boolean updateTaskSuccessBatchCount(Long taskId, int count);

    /**
     * 递增任务失败批次数。
     *
     * @param taskId 任务 ID
     * @param count 递增数量
     * @return 是否更新成功
     */
    boolean updateTaskFailedBatchCount(Long taskId, int count);

    /**
     * 按批次当前终态绝对对账任务成功和失败批次数。
     *
     * @param taskId 任务 ID
     * @param expectedSuccessBatchCount 预期旧成功批次数
     * @param expectedFailedBatchCount 预期旧失败批次数
     * @param successBatchCount 新成功批次数
     * @param failedBatchCount 新最终失败批次数
     * @return 是否命中旧快照并更新成功
     */
    boolean reconcileTaskBatchCounts(Long taskId, int expectedSuccessBatchCount,
            int expectedFailedBatchCount, int successBatchCount, int failedBatchCount);

    /**
     * 条件更新批次状态。
     *
     * @param batchId 批次 ID
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @param failStage 失败阶段
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    boolean updateBatchStatus(Long batchId, BatchStatus fromStatus, BatchStatus toStatus, FailStage failStage, String failReason);

    /**
     * 更新对象同步结果。
     *
     * @param itemId 对象明细 ID
     * @param readCount 读取数量
     * @param writeCount 写入数量
     * @param syncStatus 同步状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    boolean updateItemSyncResult(Long itemId, int readCount, int writeCount, ItemSyncStatus syncStatus, String failReason);

    /**
     * 更新对象校验结果。
     *
     * @param itemId 对象明细 ID
     * @param verifyStatus 校验状态
     * @param verifyMessage 校验说明
     * @return 是否更新成功
     */
    boolean updateItemVerifyResult(Long itemId, ItemVerifyStatus verifyStatus, String verifyMessage);

    /**
     * 更新对象清理结果。
     *
     * @param itemId 对象明细 ID
     * @param cleanCount 清理数量
     * @param cleanStatus 清理状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    boolean updateItemCleanResult(Long itemId, int cleanCount, ItemCleanStatus cleanStatus, String failReason);

    /**
     * 按 Clean 批次 owner 条件更新对象清理结果。
     *
     * @param itemId 对象明细 ID
     * @param batchId 批次 ID
     * @param workerId Clean owner
     * @param claimTime Clean 领取时间
     * @param ownerStatus owner 必须保持的批次状态
     * @param cleanCount 清理数量
     * @param cleanStatus 清理状态
     * @param failReason 失败原因
     * @return 当前 owner 是否成功更新
     */
    boolean updateItemCleanResultByOwner(Long itemId, Long batchId, String workerId, Timestamp claimTime,
            BatchStatus ownerStatus, int cleanCount, ItemCleanStatus cleanStatus, String failReason);

    /**
     * 按预期进度更新对象清理检查点。
     *
     * @param itemId 对象明细 ID
     * @param expectedOffset 更新前进度
     * @param cleanOffset 更新后进度
     * @param cleanCount 累计实际删除数量
     * @param cleanStatus 清理状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    boolean updateItemCleanProgress(Long itemId, int expectedOffset, int cleanOffset,
            int cleanCount, ItemCleanStatus cleanStatus, String failReason);

    /**
     * 查询任务控制记录。
     *
     * @param taskId 任务 ID
     * @return 任务控制记录
     */
    TaskControl getTask(Long taskId);

    /**
     * 查询批次控制记录。
     *
     * @param batchId 批次 ID
     * @return 批次控制记录
     */
    BatchControl getBatch(Long batchId);

    /**
     * 查询任务下的批次控制记录。
     *
     * @param taskId 任务 ID
     * @return 批次控制记录列表
     */
    List<BatchControl> listBatches(Long taskId);

    /**
     * 查询任务汇总所需的批次字段。
     * <p>
     * 默认实现保持自定义 ControlService 和测试替身兼容，生产实现应使用轻量字段查询。
     *
     * @param taskId 任务 ID
     * @return 仅包含状态、失败阶段和重试次数的批次列表
     */
    default List<BatchControl> listBatchSummaries(Long taskId) {
        return listBatches(taskId);
    }

    /**
     * 查询任务下指定状态的批次控制记录。
     *
     * @param taskId 任务 ID
     * @param status 批次状态
     * @return 批次控制记录列表
     */
    List<BatchControl> listBatches(Long taskId, BatchStatus status);

    /**
     * 查询可领取批次候选。
     *
     * @param taskId 任务 ID
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可领取批次候选
     */
    List<BatchControl> listClaimCandidates(Long taskId, Timestamp runningTimeoutBefore, int maxRetryCount,
            int limit);

    /**
     * 查询 TaskEngine 可执行批次候选。
     *
     * @param taskId 任务 ID
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行批次候选
     */
    List<BatchControl> listExecutableClaimCandidates(Long taskId, int maxRetryCount, int limit);

    /**
     * 判断是否存在仍处于执行链路中的活跃批次。
     * <p>
     * 用于运行期数据源刷新前保护旧连接池，不使用 RUNNING 超时过滤。
     *
     * @return true 表示存在活跃批次
     */
    boolean hasActiveBatches();

    /**
     * 判断是否仍有处于实际 Sync 写入中的 RUNNING 批次。
     *
     * @return true 表示 Sync 最后一波写入尚未结束
     */
    boolean hasRunningSyncBatches();

    /**
     * 查询 TaskEngine 可执行任务。
     *
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行任务列表
     */
    List<TaskControl> listExecutableTasks(int maxRetryCount, int limit);

    /**
     * 查询包含 RUNNING 超时恢复语义的 TaskEngine 可执行任务。
     *
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行任务列表
     */
    List<TaskControl> listExecutableTasks(Timestamp runningTimeoutBefore, int maxRetryCount, int limit);

    /**
     * 按领取信息条件更新批次状态。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @param failStage 失败阶段
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    boolean updateBatchStatusByOwner(Long batchId, String workerId, Timestamp claimTime, BatchStatus fromStatus,
            BatchStatus toStatus, FailStage failStage, String failReason);

    /**
     * 按指定批次状态和 owner 刷新执行心跳。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param ownerStatus owner 必须保持的批次状态
     * @return 是否刷新成功
     */
    boolean touchBatchHeartbeatByOwner(Long batchId, String workerId, Timestamp claimTime,
            BatchStatus ownerStatus);

    /**
     * 将 FAILED 批次恢复为 READY。
     *
     * @param batchId 批次 ID
     * @param maxRetryCount 最大重试次数
     * @return 是否恢复成功
     */
    boolean retryFailedBatchToReady(Long batchId, int maxRetryCount);

    /**
     * 按失败阶段恢复 FAILED 批次并直接领取。
     *
     * @param batchId 批次 ID
     * @param failStage 失败阶段
     * @param resumeStatus 恢复状态
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param maxRetryCount 最大重试次数
     * @return 是否领取成功
     */
    boolean claimFailedBatchForRetry(Long batchId, FailStage failStage, BatchStatus resumeStatus,
            String workerId, Timestamp claimTime, int maxRetryCount);
    /**
     * 领取 READY 批次。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @return 是否领取成功
     */
    boolean claimReadyBatch(Long batchId, String workerId, Timestamp claimTime);

    /**
     * 重新领取超时的阶段断点批次，保持状态不变并刷新 owner。
     *
     * @param batchId 批次 ID
     * @param status 当前阶段断点状态
     * @param workerId 新执行节点标识
     * @param claimTime 新领取时间
     * @param updateTimeoutBefore 断点更新时间超时边界
     * @return 是否领取成功
     */
    boolean claimResumableBatch(Long batchId, BatchStatus status, String workerId,
            Timestamp claimTime, Timestamp updateTimeoutBefore);

    /**
     * 将已超时 RUNNING 批次标记为 FAILED。
     *
     * @param batchId 批次 ID
     * @param workerId 原执行节点标识
     * @param claimTime 原领取时间
     * @param runningTimeoutBefore RUNNING 超时边界
     * @return 是否标记成功
     */
    boolean markTimedOutRunningBatchFailed(Long batchId, String workerId, Timestamp claimTime,
            Timestamp runningTimeoutBefore);

    /**
     * 查询已超时 CLEANING 批次。
     * @param cleaningTimeoutBefore CLEANING 超时边界
     * @param limit 最大候选数量
     * @return 超时 CLEANING 批次候选
     */
    List<BatchControl> listTimedOutCleaningBatches(Timestamp cleaningTimeoutBefore, int limit);

    /**
     * 将已超时 CLEANING 批次标记为 FAILED/CLEAN。
     * @param batchId 批次 ID
     * @param cleaningTimeoutBefore CLEANING 超时边界
     * @return 是否标记成功
     */
    boolean markTimedOutCleaningBatchFailed(Long batchId, Timestamp cleaningTimeoutBefore);

    /**
     * 查询批次下的对象明细控制记录。
     *
     * @param batchId 批次 ID
     * @return 对象明细控制记录列表
     */
    List<ItemControl> listItems(Long batchId);

    /**
     * 按批次和对象类型查询对象明细控制记录。
     *
     * @param batchId 批次 ID
     * @param objectType 对象类型
     * @return 对象明细控制记录列表
     */
    List<ItemControl> listItems(Long batchId, String objectType);

    /**
     * 查询可执行 Clean 的批次候选。
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行 Clean 的批次候选
     */
    List<BatchControl> listCleanableBatches(int maxRetryCount, int limit);

    /**
     * 查询存在可执行 Clean 批次的任务 ID。
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选任务数量
     * @return 可执行 Clean 的任务 ID 列表
     */
    List<Long> listCleanableTaskIds(int maxRetryCount, int limit);

    /**
     * 按任务查询可执行 Clean 的批次候选。
     * @param taskId 任务 ID
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选批次数量
     * @return 指定任务的可执行 Clean 批次候选
     */
    List<BatchControl> listCleanableBatches(Long taskId, int maxRetryCount, int limit);

    /**
     * 领取批次进入 Clean 阶段。
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param maxRetryCount 最大重试次数
     * @return 是否领取成功
     */
    boolean claimBatchForClean(Long batchId, String workerId, Timestamp claimTime, int maxRetryCount);

    /**
     * 接管 BatchExecutor 已完成 Inline 后保留的 CLEANING 批次。
     *
     * @param batchId 批次 ID
     * @param currentWorkerId 当前 owner
     * @param currentClaimTime 当前领取时间
     * @param workerId 新 Clean owner
     * @param claimTime 新领取时间
     * @return 是否接管成功
     */
    default boolean claimCleaningBatchForHandoff(Long batchId, String currentWorkerId,
            Timestamp currentClaimTime, String workerId, Timestamp claimTime) {
        return false;
    }
}
