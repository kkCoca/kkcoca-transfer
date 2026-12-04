package io.kkcoca.transfer.stage.clean;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.BatchStatus;

import java.sql.Timestamp;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Item Clean 命令，只描述执行上下文，不负责查询或领取 Item。
 *
 * @author by AI.Coding
 */
public final class ItemCleanCommand {
    private final ItemControl item;
    private final String workerId;
    private final Timestamp claimTime;
    private final BatchStatus ownerStatus;
    private final Consumer<ObjectCleanResult> completion;

    /** 创建不带完成回调的 Item Clean 命令。 */
    public ItemCleanCommand(ItemControl item, String workerId, Timestamp claimTime, BatchStatus ownerStatus) {
        this(item, workerId, claimTime, ownerStatus, null);
    }

    /** 创建带完成回调的 Item Clean 命令。 */
    public ItemCleanCommand(ItemControl item, String workerId, Timestamp claimTime,
            BatchStatus ownerStatus, Consumer<ObjectCleanResult> completion) {
        this.item = Objects.requireNonNull(item, "item");
        this.workerId = workerId;
        this.claimTime = claimTime;
        this.ownerStatus = ownerStatus;
        this.completion = completion;
    }

    /** 获取待执行 Item。 */
    public ItemControl getItem() { return item; }
    /** 获取 owner workerId。 */
    public String getWorkerId() { return workerId; }
    /** 获取 owner 领取时间。 */
    public Timestamp getClaimTime() { return claimTime; }
    /** 获取 owner 必须保持的批次状态。 */
    public BatchStatus getOwnerStatus() { return ownerStatus; }
    /** 获取异步完成回调。 */
    public Consumer<ObjectCleanResult> getCompletion() { return completion; }
}
