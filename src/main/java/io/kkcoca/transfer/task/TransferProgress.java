package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.service.ControlService;
import org.springframework.util.CollectionUtils;

import java.util.List;
import java.util.Objects;

/**
 * 转储进度汇总快照，基于控制账本查询聚合 Task 级别的批次和 Item 计数。
 * <p>
 * 只作为内部日志快照使用，不对业务开放。所有计数来自 DT_TRANSFER_TASK、DT_TRANSFER_BATCH、DT_TRANSFER_ITEM，
 * 不依赖内存计数器。
 *
 * @author by AI.Coding
 * @date 2026-09-10
 */
public final class TransferProgress {

    /** 总批次数，来自 TaskControl。 */
    private final int totalBatchCount;
    /** 成功批次数，来自 TaskControl。 */
    private final int successBatchCount;
    /** 失败批次数，来自 TaskControl。 */
    private final int failedBatchCount;
    /** 已完成批次数（成功 + 失败）。 */
    private final int completedBatchCount;
    /** 全部 Item 读取数量汇总。 */
    private final int readCount;
    /** 全部 Item 写入数量汇总。 */
    private final int writeCount;
    /** 全部 Item 清理数量汇总。 */
    private final int cleanCount;

    /** 创建不可变进度快照。 */
    TransferProgress(int totalBatchCount, int successBatchCount, int failedBatchCount,
                     int readCount, int writeCount, int cleanCount) {
        this.totalBatchCount = totalBatchCount;
        this.successBatchCount = successBatchCount;
        this.failedBatchCount = failedBatchCount;
        this.completedBatchCount = successBatchCount + failedBatchCount;
        this.readCount = readCount;
        this.writeCount = writeCount;
        this.cleanCount = cleanCount;
    }

    /**
     * 从控制账本查询并聚合任务进度快照。
     * <p>
     * 批次计数来自 TaskControl，Item 读取/写入/清理计数通过遍历全部 Batch 的 Item 聚合，
     * 确保进度值与账本一致而非依赖内存计数。
     *
     * @param controlService 控制账本服务
     * @param taskId 任务 ID
     * @return 任务进度快照，任务不存在时返回全零快照
     */
    public static TransferProgress of(ControlService controlService, Long taskId) {
        if (Objects.isNull(controlService) || Objects.isNull(taskId)) {
            return empty();
        }
        TaskControl task = controlService.getTask(taskId);
        return of(controlService, task);
    }

    /**
     * 从控制账本查询并聚合任务进度快照，复用已获取的 TaskControl 避免冗余查询。
     *
     * @param controlService 控制账本服务
     * @param task 已获取的任务控制记录，可为空
     * @return 任务进度快照，任务为空时返回全零快照
     */
    public static TransferProgress of(ControlService controlService, TaskControl task) {
        if (Objects.isNull(task) || Objects.isNull(task.getId()) || Objects.isNull(controlService)) {
            return empty();
        }
        int totalBatchCount = normalizeCount(task.getTotalBatchCount());
        int successBatchCount = normalizeCount(task.getSuccessBatchCount());
        int failedBatchCount = normalizeCount(task.getFailedBatchCount());
        int readCount = 0;
        int writeCount = 0;
        int cleanCount = 0;
        // 遍历全部 Batch 聚合 Item 计数，确保汇总值与 DT_TRANSFER_ITEM 一致。
        List<BatchControl> batches = controlService.listBatches(task.getId());
        if (!CollectionUtils.isEmpty(batches)) {
            for (BatchControl batch : batches) {
                if (Objects.isNull(batch) || Objects.isNull(batch.getId())) {
                    continue;
                }
                List<ItemControl> items = controlService.listItems(batch.getId());
                if (CollectionUtils.isEmpty(items)) {
                    continue;
                }
                for (ItemControl item : items) {
                    if (Objects.isNull(item)) {
                        continue;
                    }
                    readCount += normalizeCount(item.getReadCount());
                    writeCount += normalizeCount(item.getWriteCount());
                    cleanCount += normalizeCount(item.getCleanCount());
                }
            }
        }
        return new TransferProgress(totalBatchCount, successBatchCount, failedBatchCount,
                readCount, writeCount, cleanCount);
    }

    /** 返回全零快照，用于任务不存在或参数为空的降级场景。 */
    public static TransferProgress empty() {
        return new TransferProgress(0, 0, 0, 0, 0, 0);
    }

    /** 将可空 Integer 归一化为非负 int。 */
    private static int normalizeCount(Integer count) {
        return Objects.isNull(count) ? 0 : Math.max(count.intValue(), 0);
    }

    /** 获取总批次数。 */
    public int getTotalBatchCount() { return totalBatchCount; }

    /** 获取成功批次数。 */
    public int getSuccessBatchCount() { return successBatchCount; }

    /** 获取失败批次数。 */
    public int getFailedBatchCount() { return failedBatchCount; }

    /** 获取已完成批次数（成功 + 失败）。 */
    public int getCompletedBatchCount() { return completedBatchCount; }

    /** 获取全部 Item 读取数量汇总。 */
    public int getReadCount() { return readCount; }

    /** 获取全部 Item 写入数量汇总。 */
    public int getWriteCount() { return writeCount; }

    /** 获取全部 Item 清理数量汇总。 */
    public int getCleanCount() { return cleanCount; }

    /** 计算进度百分比，totalBatchCount 为零时返回 0。 */
    public int getProgressPercent() {
        return totalBatchCount > 0 ? (completedBatchCount * 100 / totalBatchCount) : 0;
    }
}
