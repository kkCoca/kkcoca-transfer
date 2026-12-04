package io.kkcoca.transfer.stage.sync;

import org.junit.Assert;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 数据转储同步结果测试。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncResultTest {

    /**
     * 成功结果只应表达对象类型和成功状态。
     */
    @Test
    public void successShouldOnlyExposeStatusFields() {
        SyncResult result = SyncResult.success("OrderTask");

        Assert.assertTrue(result.isSuccess());
        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals("OrderTask", result.getObjectType());
        Assert.assertNull(result.getFailReason());
    }

    /**
     * 失败结果应表达对象类型和失败原因。
     */
    @Test
    public void failureShouldExposeFailReason() {
        SyncResult result = SyncResult.failure("OrderTask", "写入失败");

        Assert.assertFalse(result.isSuccess());
        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals("OrderTask", result.getObjectType());
        Assert.assertEquals("写入失败", result.getFailReason());
    }

    /**
     * SyncResult 不应包含业务数据传递字段。
     */
    @Test
    public void resultShouldNotContainBusinessDataFields() {
        String fields = Arrays.stream(SyncResult.class.getDeclaredFields())
                .map(Field::getName)
                .collect(Collectors.joining(","));

        Assert.assertFalse(fields.contains("records"));
        Assert.assertFalse(fields.contains("objectIds"));
        Assert.assertFalse(fields.contains("caseIds"));
        Assert.assertFalse(fields.contains("processIds"));
    }
}
