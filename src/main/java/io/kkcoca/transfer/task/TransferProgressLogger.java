package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemSyncStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;

import java.util.List;
import java.util.Objects;

/**
 * 统一输出 Task、Batch 和阶段级转储进度日志。
 * <p>
 * 只负责日志格式化，不参与查询、状态变更和业务执行。所有计数由调用方通过账本实体或
 * {@link TransferProgress} 提供，确保日志汇总值与 DT_TRANSFER_TASK、DT_TRANSFER_BATCH、
 * DT_TRANSFER_ITEM 一致。
 * <p>
 * 日志字段顺序统一为：taskId → batchId → batchNo → module → stage → status →
 * 数量字段 → retryCount → elapsedMs → reason/failStage/failReason。
 *
 * @author by AI.Coding
 * @date 2026-09-10
 */
public final class TransferProgressLogger {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransferProgressLogger.class);

    /** 同步阶段标识。 */
    public static final String STAGE_SYNC = "SYNC";
    /** 校验阶段标识。 */
    public static final String STAGE_VERIFY = "VERIFY";
    /** 清理阶段标识。 */
    public static final String STAGE_CLEAN = "CLEAN";

    private TransferProgressLogger() { }

    // ==================== Task 级日志 ====================

    /**
     * 输出 Task 创建完成日志（正常范围）。
     *
     * @param taskId 任务 ID
     * @param module 业务模块
     * @param rootObjectCount 根对象总数
     * @param totalBatchCount 总批次数
     * @param batchSize 批次大小
     */
    public static void logTaskCreated(Long taskId, String module, int rootObjectCount,
            int totalBatchCount, int batchSize) {
        LOGGER.info("转储Task创建完成，taskId={}, module={}, rootObjectCount={}, totalBatchCount={}, batchSize={}",
                taskId, module, rootObjectCount, totalBatchCount, batchSize);
    }

    /**
     * 输出 Task 创建完成日志（空范围，直接 DONE）。
     *
     * @param taskId 任务 ID
     */
    public static void logTaskCreatedEmpty(Long taskId) {
        LOGGER.info("转储Task创建完成，taskId={}, rootObjectCount=0, totalBatchCount=0, status=DONE",
                taskId);
    }

    /**
     * 输出 Task 进度日志，数据来自账本快照。
     *
     * @param taskId 任务 ID
     * @param snapshot 任务进度快照
     */
    public static void logTaskProgress(Long taskId, TransferProgress snapshot) {
        if (Objects.isNull(snapshot)) {
            return;
        }
        LOGGER.info("转储Task进度，taskId={}, completedBatchCount={}, totalBatchCount={}, "
                        + "successBatchCount={}, failedBatchCount={}, progress={}%, "
                        + "readCount={}, writeCount={}, cleanCount={}",
                taskId, snapshot.getCompletedBatchCount(), snapshot.getTotalBatchCount(),
                snapshot.getSuccessBatchCount(), snapshot.getFailedBatchCount(),
                snapshot.getProgressPercent(),
                snapshot.getReadCount(), snapshot.getWriteCount(), snapshot.getCleanCount());
    }

    /**
     * 输出 Task 执行完成日志。
     *
     * @param taskId 任务 ID
     * @param status 任务最终状态
     * @param totalBatchCount 总批次数
     * @param successBatchCount 成功批次数
     * @param failedBatchCount 失败批次数
     * @param readCount 读取总数
     * @param writeCount 写入总数
     * @param cleanCount 清理总数
     * @param elapsedMs 总耗时毫秒
     */
    public static void logTaskCompleted(Long taskId, String status, int totalBatchCount,
            int successBatchCount, int failedBatchCount,
            int readCount, int writeCount, int cleanCount, long elapsedMs) {
        LOGGER.info("转储Task执行完成，taskId={}, status={}, totalBatchCount={}, "
                        + "successBatchCount={}, failedBatchCount={}, "
                        + "readCount={}, writeCount={}, cleanCount={}, elapsedMs={}",
                taskId, status, totalBatchCount, successBatchCount, failedBatchCount,
                readCount, writeCount, cleanCount, elapsedMs);
    }

    /**
     * 输出 Task 执行完成日志（空范围）。
     *
     * @param taskId 任务 ID
     */
    public static void logTaskCompletedEmpty(Long taskId) {
        LOGGER.info("转储Task执行完成，taskId={}, status=DONE, totalBatchCount=0, "
                + "successBatchCount=0, failedBatchCount=0, reason=EMPTY_SCOPE", taskId);
    }

    // ==================== Batch 级日志 ====================

    /**
     * 输出 Batch 开始执行日志。
     *
     * @param taskId 任务 ID
     * @param batchId 批次 ID
     * @param batchNo 批次序号
     * @param totalBatchCount 任务总批次数
     * @param rootObjectCount 批次根对象数
     */
    public static void logBatchStarted(Long taskId, Long batchId, int batchNo,
            int totalBatchCount, int rootObjectCount) {
        LOGGER.info("转储Batch开始执行，taskId={}, batchId={}, batchNo={}, "
                        + "totalBatchCount={}, rootObjectCount={}, stage=SYNC",
                taskId, batchId, batchNo, totalBatchCount, rootObjectCount);
    }

    /**
     * 输出 Batch 阶段完成日志（成功），按阶段类型输出不同数量字段。
     *
     * @param taskId 任务 ID
     * @param batchId 批次 ID
     * @param stage 阶段标识（SYNC/VERIFY/CLEAN）
     * @param status 阶段状态
     * @param items 批次 Item 明细列表
     * @param elapsedMs 阶段耗时毫秒
     */
    public static void logStageCompleted(Long taskId, Long batchId, String stage, String status,
            List<ItemControl> items, long elapsedMs) {
        if (Objects.equals(STAGE_SYNC, stage)) {
            logSyncStageCompleted(taskId, batchId, status, items, elapsedMs);
        } else if (Objects.equals(STAGE_VERIFY, stage)) {
            logVerifyStageCompleted(taskId, batchId, status, items, elapsedMs);
        } else if (Objects.equals(STAGE_CLEAN, stage)) {
            logCleanStageCompleted(taskId, batchId, status, items, elapsedMs);
        }
    }

    /**
     * 输出 Batch 阶段失败日志。
     *
     * @param taskId 任务 ID
     * @param batchId 批次 ID
     * @param stage 阶段标识
     * @param failedCount 失败 Item 数
     * @param retryCount 批次重试次数
     * @param reason 失败原因
     */
    public static void logStageFailed(Long taskId, Long batchId, String stage,
            int failedCount, int retryCount, String reason) {
        LOGGER.info("转储Batch阶段失败，taskId={}, batchId={}, stage={}, status=FAILED, "
                        + "failedCount={}, retryCount={}, reason={}",
                taskId, batchId, stage, failedCount, retryCount, reason);
    }

    /**
     * 输出 Batch 阶段跳过日志。
     *
     * @param taskId 任务 ID
     * @param batchId 批次 ID
     * @param stage 阶段标识
     * @param reason 跳过原因
     */
    public static void logStageSkipped(Long taskId, Long batchId, String stage, String reason) {
        LOGGER.info("转储Batch阶段跳过，taskId={}, batchId={}, stage={}, status=SKIPPED, reason={}",
                taskId, batchId, stage, reason);
    }

    /**
     * 输出 Batch 执行完成日志，含 Sync/Verify/Clean 汇总状态和读/写/清理计数。
     * <p>
     * 批次失败时额外输出 failStage、failReason 和 retryCount。
     *
     * @param batch 批次控制记录
     * @param items 批次 Item 明细列表
     * @param elapsedMs 批次总耗时毫秒
     */
    public static void logBatchCompleted(BatchControl batch, List<ItemControl> items, long elapsedMs) {
        if (Objects.isNull(batch)) {
            return;
        }
        String status = batch.getStatus();
        // 聚合 Item 级别同步、校验、清理状态，确保日志与 DT_TRANSFER_ITEM 一致。
        String syncStatus = resolveAggregateSyncStatus(items);
        String verifyStatus = resolveAggregateVerifyStatus(items);
        String cleanStatus = resolveAggregateCleanStatus(items);
        int readCount = sumReadCount(items);
        int writeCount = sumWriteCount(items);
        int cleanCount = sumCleanCount(items);
        if ("FAILED".equals(status)) {
            // 批次失败必须带失败阶段、失败原因和重试次数，便于诊断断点。
            LOGGER.info("转储Batch执行完成，taskId={}, batchId={}, batchNo={}, "
                            + "syncStatus={}, verifyStatus={}, cleanStatus={}, "
                            + "readCount={}, writeCount={}, cleanCount={}, "
                            + "status={}, failStage={}, failReason={}, retryCount={}, elapsedMs={}",
                    batch.getTaskId(), batch.getId(), batch.getBatchNo(),
                    syncStatus, verifyStatus, cleanStatus,
                    readCount, writeCount, cleanCount,
                    status, batch.getFailStage(), batch.getFailReason(),
                    normalizeRetryCount(batch.getRetryCount()), elapsedMs);
        } else {
            LOGGER.info("转储Batch执行完成，taskId={}, batchId={}, batchNo={}, "
                            + "syncStatus={}, verifyStatus={}, cleanStatus={}, "
                            + "readCount={}, writeCount={}, cleanCount={}, "
                            + "status={}, elapsedMs={}",
                    batch.getTaskId(), batch.getId(), batch.getBatchNo(),
                    syncStatus, verifyStatus, cleanStatus,
                    readCount, writeCount, cleanCount,
                    status, elapsedMs);
        }
    }

    // ==================== 阶段级日志内部实现 ====================

    /** 输出 Sync 阶段完成日志，含 Item 数、读/写计数和失败计数。 */
    private static void logSyncStageCompleted(Long taskId, Long batchId, String status,
            List<ItemControl> items, long elapsedMs) {
        int itemCount = itemCount(items);
        int readCount = sumReadCount(items);
        int writeCount = sumWriteCount(items);
        int failedCount = countItemsBySyncStatus(items, ItemSyncStatus.FAILED.name());
        LOGGER.info("转储Batch阶段完成，taskId={}, batchId={}, stage=SYNC, status={}, "
                        + "itemCount={}, readCount={}, writeCount={}, failedCount={}, elapsedMs={}",
                taskId, batchId, status, itemCount, readCount, writeCount, failedCount, elapsedMs);
    }

    /** 输出 Verify 阶段完成日志，含 Item 数、校验通过/失败计数。 */
    private static void logVerifyStageCompleted(Long taskId, Long batchId, String status,
            List<ItemControl> items, long elapsedMs) {
        int itemCount = itemCount(items);
        int verifyPassedCount = countItemsByVerifyStatus(items, ItemVerifyStatus.PASSED.name());
        int verifyFailedCount = countItemsByVerifyStatus(items, ItemVerifyStatus.FAILED.name());
        LOGGER.info("转储Batch阶段完成，taskId={}, batchId={}, stage=VERIFY, status={}, "
                        + "itemCount={}, verifyPassedCount={}, verifyFailedCount={}, elapsedMs={}",
                taskId, batchId, status, itemCount, verifyPassedCount, verifyFailedCount, elapsedMs);
    }

    /** 输出 Clean 阶段完成日志，含已清理/已跳过 Item 数、清理计数和失败计数。 */
    private static void logCleanStageCompleted(Long taskId, Long batchId, String status,
            List<ItemControl> items, long elapsedMs) {
        int cleanedItemCount = countItemsByCleanStatus(items, ItemCleanStatus.CLEANED.name());
        int skippedItemCount = countItemsByCleanStatus(items, ItemCleanStatus.SKIPPED.name());
        int cleanCount = sumCleanCount(items);
        int failedCount = countItemsByCleanStatus(items, ItemCleanStatus.FAILED.name());
        LOGGER.info("转储Batch阶段完成，taskId={}, batchId={}, stage=CLEAN, status={}, "
                        + "cleanedItemCount={}, skippedItemCount={}, cleanCount={}, "
                        + "failedCount={}, elapsedMs={}",
                taskId, batchId, status, cleanedItemCount, skippedItemCount,
                cleanCount, failedCount, elapsedMs);
    }

    // ==================== 聚合计算辅助方法 ====================

    /** 聚合同步状态：存在 FAILED 则为 FAILED，否则为 SUCCESS。 */
    private static String resolveAggregateSyncStatus(List<ItemControl> items) {
        if (CollectionUtils.isEmpty(items)) {
            return "UNKNOWN";
        }
        for (ItemControl item : items) {
            if (Objects.nonNull(item) && ItemSyncStatus.FAILED.name().equals(item.getSyncStatus())) {
                return "FAILED";
            }
        }
        return "SUCCESS";
    }

    /** 聚合校验状态：存在 FAILED 则为 FAILED，否则为 PASSED。 */
    private static String resolveAggregateVerifyStatus(List<ItemControl> items) {
        if (CollectionUtils.isEmpty(items)) {
            return "UNKNOWN";
        }
        for (ItemControl item : items) {
            if (Objects.nonNull(item) && ItemVerifyStatus.FAILED.name().equals(item.getVerifyStatus())) {
                return "FAILED";
            }
        }
        return "PASSED";
    }

    /**
     * 聚合清理状态：全部 SKIPPED 则为 SKIPPED，存在 FAILED 则为 FAILED，否则为 CLEANED。
     */
    private static String resolveAggregateCleanStatus(List<ItemControl> items) {
        if (CollectionUtils.isEmpty(items)) {
            return "UNKNOWN";
        }
        boolean allSkipped = true;
        for (ItemControl item : items) {
            if (Objects.isNull(item)) {
                continue;
            }
            if (ItemCleanStatus.FAILED.name().equals(item.getCleanStatus())) {
                return "FAILED";
            }
            if (!ItemCleanStatus.SKIPPED.name().equals(item.getCleanStatus())) {
                allSkipped = false;
            }
        }
        return allSkipped ? "SKIPPED" : "CLEANED";
    }

    /** 统计 Item 数量。 */
    private static int itemCount(List<ItemControl> items) {
        return CollectionUtils.isEmpty(items) ? 0 : items.size();
    }

    /** 按同步状态统计 Item 数量。 */
    private static int countItemsBySyncStatus(List<ItemControl> items, String targetStatus) {
        return countItemsByStatus(items, targetStatus, ItemControl::getSyncStatus);
    }

    /** 按校验状态统计 Item 数量。 */
    private static int countItemsByVerifyStatus(List<ItemControl> items, String targetStatus) {
        return countItemsByStatus(items, targetStatus, ItemControl::getVerifyStatus);
    }

    /** 按清理状态统计 Item 数量。 */
    private static int countItemsByCleanStatus(List<ItemControl> items, String targetStatus) {
        return countItemsByStatus(items, targetStatus, ItemControl::getCleanStatus);
    }

    /** 通用按字段值统计 Item 数量。 */
    private static int countItemsByStatus(List<ItemControl> items, String targetStatus,
            java.util.function.Function<ItemControl, String> statusExtractor) {
        if (CollectionUtils.isEmpty(items)) {
            return 0;
        }
        int count = 0;
        for (ItemControl item : items) {
            if (Objects.nonNull(item) && Objects.equals(targetStatus, statusExtractor.apply(item))) {
                count++;
            }
        }
        return count;
    }

    /** 汇总 Item 读取数量。 */
    private static int sumReadCount(List<ItemControl> items) {
        return sumItemField(items, ItemControl::getReadCount);
    }

    /** 汇总 Item 写入数量。 */
    private static int sumWriteCount(List<ItemControl> items) {
        return sumItemField(items, ItemControl::getWriteCount);
    }

    /** 汇总 Item 清理数量。 */
    private static int sumCleanCount(List<ItemControl> items) {
        return sumItemField(items, ItemControl::getCleanCount);
    }

    /** 通用汇总 Item 整数字段。 */
    private static int sumItemField(List<ItemControl> items,
            java.util.function.Function<ItemControl, Integer> valueExtractor) {
        if (CollectionUtils.isEmpty(items)) {
            return 0;
        }
        int sum = 0;
        for (ItemControl item : items) {
            if (Objects.nonNull(item)) {
                Integer value = valueExtractor.apply(item);
                sum += Objects.isNull(value) ? 0 : Math.max(value.intValue(), 0);
            }
        }
        return sum;
    }

    /** 将可空重试次数归一化为非负整数。 */
    private static int normalizeRetryCount(Integer retryCount) {
        return Objects.isNull(retryCount) ? 0 : Math.max(retryCount.intValue(), 0);
    }
}
