package io.kkcoca.transfer.stage.verify;

import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import io.kkcoca.transfer.control.service.ControlService;
import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 默认 Verify 测试，验证空 Verify 只补齐 Item 校验账本，不升级为业务一致性校验。
 *
 * @author by AI.Coding
 * @date 2026-06-25
 */
public class DefaultVerifierTest {

    /**
     * 空对象明细列表应失败。
     */
    @Test
    public void verifyShouldFailWhenNoItems() {
        ControlService controlService = stubListItems(Collections.<ItemControl>emptyList());

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("无对象明细"));
    }

    /**
     * 默认 Verify 应将 Item 标记为 PASSED。
     */
    @Test
    public void verifyShouldSucceedWhenAllItemsSyncedAndCountsMatch() {
        ControlService controlService = stubListItems(
                Arrays.asList(item("OrderHeader", "SUCCESS", 5, 5)));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
        Assert.assertNull(result.getFailReason());
        verify(controlService).updateItemVerifyResult(eq(100L), eq(ItemVerifyStatus.PASSED), isNull());
    }

    /**
     * 默认 Verify 不应根据同步状态判定失败。
     */
    @Test
    public void verifyShouldPassWhenItemSyncStatusIsFailed() {
        ControlService controlService = stubListItems(
                Arrays.asList(item("OrderHeader", "FAILED", 5, 0)));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
        verify(controlService).updateItemVerifyResult(eq(100L), eq(ItemVerifyStatus.PASSED), isNull());
    }

    /**
     * 默认 Verify 不应根据读写数量判定失败。
     */
    @Test
    public void verifyShouldPassWhenReadCountMismatchWriteCount() {
        ControlService controlService = stubListItems(
                Arrays.asList(item("OrderHeader", "SUCCESS", 5, 3)));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
        verify(controlService).updateItemVerifyResult(eq(100L), eq(ItemVerifyStatus.PASSED), isNull());
    }

    /**
     * 校验状态回写失败时批次校验必须失败，禁止账本未落地却继续推进。
     */
    @Test
    public void verifyShouldFailWhenVerifyStatusUpdateFails() {
        ControlService controlService = stubListItems(
                Arrays.asList(item("OrderHeader", "SUCCESS", 5, 5)));
        when(controlService.updateItemVerifyResult(any(), any(ItemVerifyStatus.class), any())).thenReturn(false);

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("校验状态回写失败"));
    }

    /**
     * 多个 Item 即使账本内容不一致也只应补齐 PASSED 状态。
     */
    @Test
    public void verifyShouldPassAllItemsWithoutBusinessValidation() {
        ControlService controlService = stubListItems(Arrays.asList(
                item(101L, "OrderTask", "SUCCESS", 5, 5),
                item(102L, "OrderContent", "FAILED", 5, 0)));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
        verify(controlService).updateItemVerifyResult(eq(101L), eq(ItemVerifyStatus.PASSED), isNull());
        verify(controlService).updateItemVerifyResult(eq(102L), eq(ItemVerifyStatus.PASSED), isNull());
    }

    /**
     * Verify 部分落账后重试时应跳过已 PASSED 的 Item，只补齐尚未完成的账本。
     */
    @Test
    public void verifyShouldSkipPassedItemsWhenRetryingPartialProgress() {
        ItemControl passedItem = item(101L, "OrderTask", "SUCCESS", 5, 5);
        passedItem.setVerifyStatus(ItemVerifyStatus.PASSED.name());
        ItemControl pendingItem = item(102L, "OrderContent", "SUCCESS", 5, 5);
        pendingItem.setVerifyStatus(ItemVerifyStatus.NOT_VERIFIED.name());
        ControlService controlService = stubListItems(Arrays.asList(passedItem, pendingItem));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
        verify(controlService, never()).updateItemVerifyResult(
                eq(101L), eq(ItemVerifyStatus.PASSED), isNull());
        verify(controlService).updateItemVerifyResult(
                eq(102L), eq(ItemVerifyStatus.PASSED), isNull());
    }

    /**
     * 多个 item 全部一致应成功。
     */
    @Test
    public void verifyShouldSucceedWhenMultipleItemsAllConsistent() {
        ControlService controlService = stubListItems(Arrays.asList(
                item("OrderHeader", "SUCCESS", 5, 5),
                item("OrderTask", "SUCCESS", 10, 10)));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
    }

    /**
     * readCount 和 writeCount 均为 null 时应视为 0 且一致，返回成功。
     */
    @Test
    public void verifyShouldSucceedWhenCountsAreNull() {
        ControlService controlService = stubListItems(
                Arrays.asList(item("OrderHeader", "SUCCESS", null, null)));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
    }

    /**
     * syncStatus 为空时默认 Verify 仍只补齐 PASSED 状态。
     */
    @Test
    public void verifyShouldPassWhenSyncStatusIsNull() {
        ControlService controlService = stubListItems(
                Arrays.asList(item("OrderHeader", null, 5, 5)));

        VerifyResult result = new DefaultVerifier(controlService).verify(100L);

        Assert.assertFalse(result.hasFailure());
        verify(controlService).updateItemVerifyResult(eq(100L), eq(ItemVerifyStatus.PASSED), isNull());
    }

    /**
     * batchId 为 null 且无对象明细时应返回失败，不抛空指针。
     */
    @Test
    public void verifyShouldFailWhenBatchIdIsNullAndNoItems() {
        ControlService controlService = mock(ControlService.class);
        when(controlService.listItems(any())).thenReturn(Collections.<ItemControl>emptyList());

        VerifyResult result = new DefaultVerifier(controlService).verify(null);

        Assert.assertTrue(result.hasFailure());
        Assert.assertTrue(result.getFailReason().contains("无对象明细"));
    }

    /**
     * 构造测试对象明细。
     *
     * @param objectType 对象类型
     * @param syncStatus 同步状态
     * @param readCount 读取数量
     * @param writeCount 写入数量
     * @return 对象明细
     */
    private ItemControl item(String objectType, String syncStatus, Integer readCount, Integer writeCount) {
        return item(100L, objectType, syncStatus, readCount, writeCount);
    }

    /**
     * 构造指定 ID 的测试对象明细。
     *
     * @param id 对象明细 ID
     * @param objectType 对象类型
     * @param syncStatus 同步状态
     * @param readCount 读取数量
     * @param writeCount 写入数量
     * @return 对象明细
     */
    private ItemControl item(Long id, String objectType, String syncStatus, Integer readCount,
            Integer writeCount) {
        ItemControl item = new ItemControl();
        item.setId(id);
        item.setObjectType(objectType);
        item.setSyncStatus(syncStatus);
        item.setReadCount(readCount);
        item.setWriteCount(writeCount);
        return item;
    }

    /**
     * 构造桩控制账本服务，listItems 返回预设明细。
     *
     * @param items 对象明细列表
     * @return 桩控制账本服务
     */
    private ControlService stubListItems(java.util.List<ItemControl> items) {
        ControlService controlService = mock(ControlService.class);
        when(controlService.listItems(any())).thenReturn(items);
        when(controlService.updateItemVerifyResult(any(), any(ItemVerifyStatus.class), any())).thenReturn(true);
        return controlService;
    }
}
