package io.kkcoca.transfer.stage.verify;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.service.ControlService;

import java.util.List;
import java.util.Objects;

/**
 * 数据转储默认空 Verify，只负责补齐 Item 校验账本和桥接批次状态。
 *
 * @author by AI.Coding
 * @date 2026-05-27
 */
public class DefaultVerifier implements Verifier {

    /** 控制账本服务。 */
    private final ControlService controlService;

    /**
     * 构造默认 Verify。
     *
     * @param controlService 控制账本服务
     */
    public DefaultVerifier(ControlService controlService) {
        this.controlService = controlService;
    }

    /** {@inheritDoc} */
    @Override
    public VerifyResult verify(Long batchId) {
        List<ItemControl> items = controlService.listItems(batchId);
        if (Objects.isNull(items) || items.isEmpty()) {
            return VerifyResult.failure("批次[" + batchId + "]无对象明细记录");
        }
        for (ItemControl item : items) {
            if (ItemVerifyStatus.PASSED.name().equals(item.getVerifyStatus())) {
                // Verify 可能在部分 Item 已落账后重试；跳过已完成项，避免 MySQL changed-rows 语义把幂等更新误判为失败。
                continue;
            }
            // 默认 Verify 不校验 syncStatus 和读写数量，只补齐 PASSED 账本供后续 Clean 收敛。
            if (!updateVerifyResult(item, ItemVerifyStatus.PASSED, null)) {
                return VerifyResult.failure(verifyUpdateFailure(item, ItemVerifyStatus.PASSED));
            }
        }
        return VerifyResult.success();
    }

    /**
     * 回写对象校验账本，保证批次状态与 Item 状态一致。
     *
     * @param item 对象账本
     * @param status 校验状态
     * @param message 校验信息
     * @return 是否回写成功
     */
    private boolean updateVerifyResult(ItemControl item, ItemVerifyStatus status, String message) {
        return controlService.updateItemVerifyResult(item.getId(), status, message);
    }

    /**
     * 构造对象校验状态回写失败原因。
     *
     * @param item 对象账本
     * @param status 目标校验状态
     * @return 失败原因
     */
    private String verifyUpdateFailure(ItemControl item, ItemVerifyStatus status) {
        return "对象[" + item.getObjectType() + "]校验状态回写失败: " + status.name();
    }

}
