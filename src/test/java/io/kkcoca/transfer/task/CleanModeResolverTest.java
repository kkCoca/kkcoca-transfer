package io.kkcoca.transfer.task;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;

/**
 * 清理模式解析器测试。
 *
 * @author by AI.Coding
 * @date 2026-07-11
 */
public class CleanModeResolverTest {

    /** 解析器应按 objectType 返回定义中的清理模式，未知对象保持 Inline 默认值。 */
    @Test
    public void resolverShouldUseDefinitionModeAndDefaultUnknownToInline() {
        CleanModeResolver resolver = new CleanModeResolver(Arrays.asList(
                TransferObjectDefinition.of("InlineObject", "INLINE_TABLE", io.kkcoca.transfer.test.TestTransferRecord.class),
                TransferObjectDefinition.of("ScheduledObject", "SCHEDULED_TABLE", io.kkcoca.transfer.test.TestTransferRecord.class)
                        .withTableScheduledClean().withCleanConcurrency(2)));

        Assert.assertTrue(resolver.isInline("InlineObject"));
        Assert.assertTrue(resolver.isTableScheduled("ScheduledObject"));
        Assert.assertTrue(resolver.isInline("UnknownObject"));
        Assert.assertEquals(1, resolver.resolveCleanConcurrency("InlineObject"));
        Assert.assertEquals(2, resolver.resolveCleanConcurrency("ScheduledObject"));
        Assert.assertEquals(1, resolver.resolveCleanConcurrency("UnknownObject"));
    }

}
