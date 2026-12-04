package io.kkcoca.transfer.control.service;

import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.dao.ItemControlDao;
import io.kkcoca.transfer.control.dao.TaskControlDao;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemSyncStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.exception.ControlException;
import io.kkcoca.transfer.util.IdService;
import org.springframework.dao.DataAccessException;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * 数据转储控制账本服务实现。
 *
 * @author by AI.Coding
 * @date 2026-05-06
 */
public class ControlServiceImpl implements ControlService {

    /** 任务控制 DAO。 */
    private TaskControlDao taskControlDao;
    /** 批次控制 DAO。 */
    private BatchControlDao batchControlDao;
    /** 对象明细控制 DAO。 */
    private ItemControlDao itemControlDao;
    /** 控制账本统一 ID 服务。 */
    private IdService idService;

    /**
     * 设置任务控制 DAO。
     *
     * @param taskControlDao 任务控制 DAO
     */
    public void setTaskControlDao(TaskControlDao taskControlDao) { this.taskControlDao = taskControlDao; }

    /**
     * 设置批次控制 DAO。
     *
     * @param batchControlDao 批次控制 DAO
     */
    public void setBatchControlDao(BatchControlDao batchControlDao) { this.batchControlDao = batchControlDao; }

    /**
     * 设置对象明细控制 DAO。
     *
     * @param itemControlDao 对象明细控制 DAO
     */
    public void setItemControlDao(ItemControlDao itemControlDao) { this.itemControlDao = itemControlDao; }

    /**
     * 设置控制账本统一 ID 服务。
     *
     * @param idService 统一 ID 服务
     */
    public void setIdService(IdService idService) { this.idService = idService; }

    /**
     * 创建任务控制记录。
     *
     * @param task 任务控制记录
     * @return 任务 ID
     */
    @Override
    public Long createTask(TaskControl task) {
        try {
            // 生产调用方不再生成 ID，仅兼容已有测试传入的预设 ID。
            if (Objects.isNull(task.getId())) {
                task.setId(idService.nextTaskId());
            }
            taskControlDao.save(task);
            return task.getId();
        } catch (DataAccessException e) {
            throw new ControlException("创建数据转储任务控制记录失败", e);
        }
    }

    /**
     * 创建批次控制记录。
     *
     * @param batch 批次控制记录
     * @return 批次 ID
     */
    @Override
    public Long createBatch(BatchControl batch) {
        try {
            // 批次 ID 在控制账本入口统一生成，预设 ID 保持不变。
            if (Objects.isNull(batch.getId())) {
                batch.setId(idService.nextBatchId());
            }
            batchControlDao.save(batch);
            return batch.getId();
        } catch (DataAccessException e) {
            throw new ControlException("创建数据转储批次控制记录失败", e);
        }
    }

    /**
     * 创建对象明细控制记录。
     *
     * @param item 对象明细控制记录
     * @return 对象明细 ID
     */
    @Override
    public Long createItem(ItemControl item) {
        try {
            // 对象明细 ID 在控制账本入口统一生成，预设 ID 保持不变。
            if (Objects.isNull(item.getId())) {
                item.setId(idService.nextItemId());
            }
            itemControlDao.save(item);
            return item.getId();
        } catch (DataAccessException e) {
            throw new ControlException("创建数据转储对象明细控制记录失败", e);
        }
    }

    /**
     * 条件更新任务状态。
     *
     * @param taskId 任务 ID
     * @param fromStatus 原状态
     * @param toStatus 目标状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    @Override
    public boolean updateTaskStatus(Long taskId, TaskStatus fromStatus, TaskStatus toStatus, String failReason) {
        try {
            return taskControlDao.updateStatus(taskId, fromStatus.name(), toStatus.name(), failReason);
        } catch (DataAccessException e) {
            throw new ControlException("更新数据转储任务状态失败", e);
        }
    }

    /**
     * 更新任务总批次数。
     *
     * @param taskId 任务 ID
     * @param totalBatchCount 总批次数
     * @return 是否更新成功
     */
    @Override
    public boolean updateTaskTotalBatchCount(Long taskId, int totalBatchCount) {
        try {
            return taskControlDao.updateTotalBatchCount(taskId, totalBatchCount);
        } catch (DataAccessException e) {
            throw new ControlException("更新数据转储任务总批次数失败", e);
        }
    }

    /**
     * 递增任务成功批次数。
     *
     * @param taskId 任务 ID
     * @param count 递增数量
     * @return 是否更新成功
     */
    @Override
    public boolean updateTaskSuccessBatchCount(Long taskId, int count) {
        try {
            return taskControlDao.increaseSuccessBatchCount(taskId, count);
        } catch (DataAccessException e) {
            throw new ControlException("递增数据转储任务成功批次数失败", e);
        }
    }

    /**
     * 递增任务失败批次数。
     *
     * @param taskId 任务 ID
     * @param count 递增数量
     * @return 是否更新成功
     */
    @Override
    public boolean updateTaskFailedBatchCount(Long taskId, int count) {
        try {
            return taskControlDao.increaseFailedBatchCount(taskId, count);
        } catch (DataAccessException e) {
            throw new ControlException("递增数据转储任务失败批次数失败", e);
        }
    }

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
    @Override
    public boolean reconcileTaskBatchCounts(Long taskId, int expectedSuccessBatchCount,
            int expectedFailedBatchCount, int successBatchCount, int failedBatchCount) {
        try {
            return taskControlDao.updateBatchCounts(taskId, expectedSuccessBatchCount,
                    expectedFailedBatchCount, successBatchCount, failedBatchCount);
        } catch (DataAccessException e) {
            throw new ControlException("对账数据转储任务批次数失败", e);
        }
    }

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
    @Override
    public boolean updateBatchStatus(Long batchId, BatchStatus fromStatus, BatchStatus toStatus, FailStage failStage, String failReason) {
        try {
            // 控制账本统一收口状态流转，避免调用方越权跳过执行阶段。
            validateBatchStatusTransition(fromStatus, toStatus, failStage, failReason);
            String failStageName = Objects.isNull(failStage) ? null : failStage.name();
            return batchControlDao.updateStatus(batchId, fromStatus.name(), toStatus.name(), failStageName, failReason);
        } catch (DataAccessException e) {
            throw new ControlException("更新数据转储批次状态失败", e);
        }
    }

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
    @Override
    public boolean updateItemSyncResult(Long itemId, int readCount, int writeCount, ItemSyncStatus syncStatus, String failReason) {
        try {
            return itemControlDao.updateSyncResult(itemId, readCount, writeCount, syncStatus.name(), failReason);
        } catch (DataAccessException e) {
            throw new ControlException("更新数据转储对象同步结果失败", e);
        }
    }

    /**
     * 更新对象校验结果。
     *
     * @param itemId 对象明细 ID
     * @param verifyStatus 校验状态
     * @param verifyMessage 校验说明
     * @return 是否更新成功
     */
    @Override
    public boolean updateItemVerifyResult(Long itemId, ItemVerifyStatus verifyStatus, String verifyMessage) {
        try {
            return itemControlDao.updateVerifyResult(itemId, verifyStatus.name(), verifyMessage);
        } catch (DataAccessException e) {
            throw new ControlException("更新数据转储对象校验结果失败", e);
        }
    }

    /**
     * 更新对象清理结果。
     *
     * @param itemId 对象明细 ID
     * @param cleanCount 清理数量
     * @param cleanStatus 清理状态
     * @param failReason 失败原因
     * @return 是否更新成功
     */
    @Override
    public boolean updateItemCleanResult(Long itemId, int cleanCount, ItemCleanStatus cleanStatus, String failReason) {
        try {
            return itemControlDao.updateCleanResult(itemId, cleanCount, cleanStatus.name(), failReason);
        } catch (DataAccessException e) {
            throw new ControlException("更新数据转储对象清理结果失败", e);
        }
    }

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
    @Override
    public boolean updateItemCleanProgress(Long itemId, int expectedOffset, int cleanOffset,
            int cleanCount, ItemCleanStatus cleanStatus, String failReason) {
        try {
            return itemControlDao.updateCleanProgress(itemId, expectedOffset, cleanOffset,
                    cleanCount, cleanStatus.name(), failReason);
        } catch (DataAccessException e) {
            throw new ControlException("更新数据转储对象清理进度失败", e);
        }
    }

    /**
     * 查询任务控制记录。
     *
     * @param taskId 任务 ID
     * @return 任务控制记录
     */
    @Override
    public TaskControl getTask(Long taskId) {
        try {
            return taskControlDao.get(taskId);
        } catch (DataAccessException e) {
            throw new ControlException("查询数据转储任务控制记录失败", e);
        }
    }

    /**
     * 查询批次控制记录。
     *
     * @param batchId 批次 ID
     * @return 批次控制记录
     */
    @Override
    public BatchControl getBatch(Long batchId) {
        try {
            return batchControlDao.get(batchId);
        } catch (DataAccessException e) {
            throw new ControlException("查询数据转储批次控制记录失败", e);
        }
    }

    /**
     * 查询任务下的批次控制记录。
     *
     * @param taskId 任务 ID
     * @return 批次控制记录列表
     */
    @Override
    public List<BatchControl> listBatches(Long taskId) {
        try {
            return batchControlDao.listByTaskId(taskId);
        } catch (DataAccessException e) {
            throw new ControlException("查询数据转储批次控制记录失败", e);
        }
    }

    /**
     * 查询任务汇总所需的批次字段。
     *
     * @param taskId 任务 ID
     * @return 仅包含状态、失败阶段和重试次数的批次列表
     */
    @Override
    public List<BatchControl> listBatchSummaries(Long taskId) {
        try {
            return batchControlDao.listSummaryByTaskId(taskId);
        } catch (DataAccessException e) {
            throw new ControlException("查询数据转储批次汇总字段失败", e);
        }
    }

    /**
     * 查询任务下指定状态的批次控制记录。
     *
     * @param taskId 任务 ID
     * @param status 批次状态
     * @return 批次控制记录列表
     */
    @Override
    public List<BatchControl> listBatches(Long taskId, BatchStatus status) {
        try {
            return batchControlDao.listByTaskIdAndStatus(taskId, status.name());
        } catch (DataAccessException e) {
            throw new ControlException("按状态查询数据转储批次控制记录失败", e);
        }
    }

    /**
     * 查询可领取批次候选。
     *
     * @param taskId 任务 ID
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可领取批次候选
     */
    @Override
    public List<BatchControl> listClaimCandidates(Long taskId, Timestamp runningTimeoutBefore,
            int maxRetryCount, int limit) {
        try {
            return batchControlDao.listClaimCandidates(taskId, runningTimeoutBefore, maxRetryCount, limit);
        } catch (DataAccessException e) {
            throw new ControlException("查询可领取数据转储批次失败", e);
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean updateItemCleanResultByOwner(Long itemId, Long batchId, String workerId, Timestamp claimTime,
            BatchStatus ownerStatus, int cleanCount, ItemCleanStatus cleanStatus, String failReason) {
        try {
            return itemControlDao.updateCleanResultByOwner(itemId, batchId, workerId, claimTime,
                    ownerStatus.name(), cleanCount, cleanStatus.name(), failReason);
        } catch (DataAccessException e) {
            throw new ControlException("按Clean owner更新数据转储对象清理结果失败", e);
        }
    }

    /**
     * 查询 TaskEngine 可执行批次候选。
     *
     * @param taskId 任务 ID
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行批次候选
     */
    @Override
    public List<BatchControl> listExecutableClaimCandidates(Long taskId, int maxRetryCount, int limit) {
        try {
            return batchControlDao.listExecutableClaimCandidates(taskId, maxRetryCount, limit);
        } catch (DataAccessException e) {
            throw new ControlException("查询TaskEngine可执行数据转储批次失败", e);
        }
    }

    /**
     * 判断是否存在仍处于执行链路中的活跃批次。
     *
     * @return true 表示存在活跃批次
     */
    @Override
    public boolean hasActiveBatches() {
        try {
            return batchControlDao.hasActiveBatches();
        } catch (DataAccessException e) {
            throw new ControlException("查询活跃数据转储批次失败", e);
        }
    }

    /**
     * 判断是否仍有实际执行 Sync 写入的 RUNNING 批次。
     *
     * @return true 表示 Sync 最后一波写入尚未结束
     */
    @Override
    public boolean hasRunningSyncBatches() {
        try {
            return batchControlDao.hasRunningSyncBatches();
        } catch (DataAccessException e) {
            throw new ControlException("查询运行中Sync批次失败", e);
        }
    }

    /**
     * 查询 TaskEngine 可执行任务。
     *
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行任务列表
     */
    @Override
    public List<TaskControl> listExecutableTasks(int maxRetryCount, int limit) {
        try {
            return taskControlDao.listExecutableTasks(maxRetryCount, limit);
        } catch (DataAccessException e) {
            throw new ControlException("查询TaskEngine可执行数据转储任务失败", e);
        }
    }

    /**
     * 查询包含 RUNNING 超时恢复语义的 TaskEngine 可执行任务。
     *
     * @param runningTimeoutBefore RUNNING 超时边界
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行任务列表
     */
    @Override
    public List<TaskControl> listExecutableTasks(Timestamp runningTimeoutBefore, int maxRetryCount, int limit) {
        try {
            return taskControlDao.listExecutableTasks(runningTimeoutBefore, maxRetryCount, limit);
        } catch (DataAccessException e) {
            throw new ControlException("查询TaskEngine可执行数据转储任务失败", e);
        }
    }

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
    @Override
    public boolean updateBatchStatusByOwner(Long batchId, String workerId, Timestamp claimTime,
            BatchStatus fromStatus, BatchStatus toStatus, FailStage failStage,
            String failReason) {
        try {
        // 批次执行器只能推进自己领取的批次，避免 RUNNING 超时恢复后旧 worker 覆盖新状态。
            validateBatchStatusTransition(fromStatus, toStatus, failStage, failReason);
            String failStageName = Objects.isNull(failStage) ? null : failStage.name();
            return batchControlDao.updateStatusByOwner(batchId, workerId, claimTime, fromStatus.name(), toStatus.name(),
                    failStageName, failReason);
        } catch (DataAccessException e) {
            throw new ControlException("按领取信息更新数据转储批次状态失败", e);
        }
    }

    /** 校验批次状态流转，控制账本内部不暴露独立状态服务。 */
    private void validateBatchStatusTransition(BatchStatus fromStatus, BatchStatus toStatus,
            FailStage failStage, String failReason) {
        if (Objects.isNull(fromStatus) || Objects.isNull(toStatus)) {
            throw new ControlException("批次状态不能为空");
        }
        if (BatchStatus.FAILED.equals(toStatus)) {
            validateFailedBatchTransition(fromStatus, failStage, failReason);
            return;
        }
        if (!allowedBatchTargets(fromStatus).contains(toStatus)) {
            throw new ControlException("非法批次状态流转：" + fromStatus.name()
                    + "->" + toStatus.name());
        }
    }

    /** 返回指定批次状态允许进入的下一阶段。 */
    private List<BatchStatus> allowedBatchTargets(BatchStatus fromStatus) {
        if (BatchStatus.READY.equals(fromStatus)) {
            return Arrays.asList(BatchStatus.RUNNING);
        }
        if (BatchStatus.RUNNING.equals(fromStatus)) {
            return Arrays.asList(BatchStatus.SYNC_DONE);
        }
        if (BatchStatus.SYNC_DONE.equals(fromStatus)) {
            return Arrays.asList(BatchStatus.VERIFY_DONE);
        }
        if (BatchStatus.VERIFY_DONE.equals(fromStatus)) {
            return Arrays.asList(BatchStatus.CLEANING, BatchStatus.CLEAN_DONE);
        }
        if (BatchStatus.CLEANING.equals(fromStatus)) {
            return Arrays.asList(BatchStatus.CLEAN_DONE);
        }
        if (BatchStatus.CLEAN_DONE.equals(fromStatus)) {
            return Arrays.asList(BatchStatus.DONE);
        }
        return Arrays.asList();
    }

    /** 校验批次进入失败状态时必须保留失败依据。 */
    private void validateFailedBatchTransition(BatchStatus fromStatus,
            FailStage failStage, String failReason) {
        if (BatchStatus.DONE.equals(fromStatus)) {
            throw new ControlException("DONE批次不允许标记为失败");
        }
        if (Objects.isNull(failStage) || !StringUtils.hasText(failReason)) {
            throw new ControlException("批次失败必须记录失败阶段和失败原因");
        }
    }

    /**
     * 按指定状态和 owner 刷新批次进度心跳。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param ownerStatus owner 必须保持的批次状态
     * @return 是否刷新成功
     */
    @Override
    public boolean touchBatchHeartbeatByOwner(Long batchId, String workerId, Timestamp claimTime,
            BatchStatus ownerStatus) {
        try {
            return batchControlDao.touchBatchHeartbeatByOwner(
                    batchId, workerId, claimTime, ownerStatus.name());
        } catch (DataAccessException e) {
            throw new ControlException("按owner刷新批次心跳失败", e);
        }
    }

    /**
     * 将 FAILED 批次恢复为 READY。
     *
     * @param batchId 批次 ID
     * @param maxRetryCount 最大重试次数
     * @return 是否恢复成功
     */
    @Override
    public boolean retryFailedBatchToReady(Long batchId, int maxRetryCount) {
        try {
            return batchControlDao.retryFailedBatchToReady(batchId, maxRetryCount);
        } catch (DataAccessException e) {
            throw new ControlException("恢复FAILED数据转储批次失败", e);
        }
    }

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
    @Override
    public boolean claimFailedBatchForRetry(Long batchId, FailStage failStage, BatchStatus resumeStatus,
            String workerId, Timestamp claimTime, int maxRetryCount) {
        try {
            String failStageName = Objects.isNull(failStage) ? null : failStage.name();
            String resumeStatusName = Objects.isNull(resumeStatus) ? null : resumeStatus.name();
            return batchControlDao.claimFailedBatchForRetry(batchId, failStageName, resumeStatusName,
                    workerId, claimTime, maxRetryCount);
        } catch (DataAccessException e) {
            throw new ControlException("恢复并领取FAILED数据转储批次失败", e);
        }
    }
    /**
     * 领取 READY 批次。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @return 是否领取成功
     */
    @Override
    public boolean claimReadyBatch(Long batchId, String workerId, Timestamp claimTime) {
        try {
            return batchControlDao.claimReadyBatch(batchId, workerId, claimTime);
        } catch (DataAccessException e) {
            throw new ControlException("领取READY数据转储批次失败", e);
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean claimResumableBatch(Long batchId, BatchStatus status, String workerId,
            Timestamp claimTime, Timestamp updateTimeoutBefore) {
        try {
            return batchControlDao.claimResumableBatch(batchId, status.name(), workerId,
                    claimTime, updateTimeoutBefore);
        } catch (DataAccessException e) {
            throw new ControlException("重新领取阶段断点数据转储批次失败", e);
        }
    }

    /**
     * 将已超时 RUNNING 批次标记为 FAILED。
     *
     * @param batchId 批次 ID
     * @param workerId 原执行节点标识
     * @param claimTime 原领取时间
     * @param runningTimeoutBefore RUNNING 超时边界
     * @return 是否标记成功
     */
    @Override
    public boolean markTimedOutRunningBatchFailed(Long batchId, String workerId, Timestamp claimTime,
            Timestamp runningTimeoutBefore) {
        try {
            return batchControlDao.markTimedOutRunningBatchFailed(batchId, workerId, claimTime,
                    runningTimeoutBefore);
        } catch (DataAccessException e) {
            throw new ControlException("标记超时数据转储批次失败", e);
        }
    }

    /**
     * 查询已超时 CLEANING 批次。
     *
     * @param cleaningTimeoutBefore CLEANING 超时边界
     * @param limit 最大候选数量
     * @return 超时 CLEANING 批次候选
     */
    @Override
    public List<BatchControl> listTimedOutCleaningBatches(Timestamp cleaningTimeoutBefore, int limit) {
        try {
            return batchControlDao.listTimedOutCleaningBatches(cleaningTimeoutBefore, limit);
        } catch (DataAccessException e) {
            throw new ControlException("查询超时Clean数据转储批次失败", e);
        }
    }

    /**
     * 将已超时 CLEANING 批次标记为 FAILED/CLEAN。
     *
     * @param batchId 批次 ID
     * @param cleaningTimeoutBefore CLEANING 超时边界
     * @return 是否标记成功
     */
    @Override
    public boolean markTimedOutCleaningBatchFailed(Long batchId, Timestamp cleaningTimeoutBefore) {
        try {
            return batchControlDao.markTimedOutCleaningBatchFailed(batchId, cleaningTimeoutBefore);
        } catch (DataAccessException e) {
            throw new ControlException("标记超时Clean数据转储批次失败", e);
        }
    }

    /**
     * 查询批次下的对象明细控制记录。
     *
     * @param batchId 批次 ID
     * @return 对象明细控制记录列表
     */
    @Override
    public List<ItemControl> listItems(Long batchId) {
        try {
            return itemControlDao.listByBatchId(batchId);
        } catch (DataAccessException e) {
            throw new ControlException("查询数据转储对象明细控制记录失败", e);
        }
    }


    /**
     * 查询可执行 Clean 的批次候选。
     *
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选数量
     * @return 可执行 Clean 的批次候选
     */
    @Override
    public List<BatchControl> listCleanableBatches(int maxRetryCount, int limit) {
        try {
            return batchControlDao.listCleanableBatches(maxRetryCount, limit);
        } catch (DataAccessException e) {
            throw new ControlException("查询可清理数据转储批次失败", e);
        }
    }

    /**
     * 查询存在可执行 Clean 批次的任务 ID。
     *
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选任务数量
     * @return 可执行 Clean 的任务 ID 列表
     */
    @Override
    public List<Long> listCleanableTaskIds(int maxRetryCount, int limit) {
        try {
            return batchControlDao.listCleanableTaskIds(maxRetryCount, limit);
        } catch (DataAccessException e) {
            throw new ControlException("查询可清理数据转储任务失败", e);
        }
    }

    /**
     * 按任务查询可执行 Clean 的批次候选。
     *
     * @param taskId 任务 ID
     * @param maxRetryCount 最大重试次数
     * @param limit 最大候选批次数量
     * @return 指定任务的可执行 Clean 批次候选
     */
    @Override
    public List<BatchControl> listCleanableBatches(Long taskId, int maxRetryCount, int limit) {
        try {
            return batchControlDao.listCleanableBatches(taskId, maxRetryCount, limit);
        } catch (DataAccessException e) {
            throw new ControlException("按任务查询可清理数据转储批次失败", e);
        }
    }

    /**
     * 领取批次进入 Clean 阶段。
     *
     * @param batchId 批次 ID
     * @param workerId 执行节点标识
     * @param claimTime 领取时间
     * @param maxRetryCount 最大重试次数
     * @return 是否领取成功
     */
    @Override
    public boolean claimBatchForClean(Long batchId, String workerId, Timestamp claimTime, int maxRetryCount) {
        try {
            return batchControlDao.claimBatchForClean(batchId, workerId, claimTime, maxRetryCount);
        } catch (DataAccessException e) {
            throw new ControlException("领取Clean数据转储批次失败", e);
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean claimCleaningBatchForHandoff(Long batchId, String currentWorkerId,
            Timestamp currentClaimTime, String workerId, Timestamp claimTime) {
        try {
            return batchControlDao.claimCleaningBatchForHandoff(batchId, currentWorkerId,
                    currentClaimTime, workerId, claimTime);
        } catch (RuntimeException e) {
            throw new ControlException("接管CLEANING批次失败", e);
        }
    }
    /**
     * 按批次和对象类型查询对象明细控制记录。
     *
     * @param batchId 批次 ID
     * @param objectType 对象类型
     * @return 对象明细控制记录列表
     */
    @Override
    public List<ItemControl> listItems(Long batchId, String objectType) {
        try {
            return itemControlDao.listByBatchIdAndObjectType(batchId, objectType);
        } catch (DataAccessException e) {
            throw new ControlException("按对象类型查询数据转储对象明细控制记录失败", e);
        }
    }

}
