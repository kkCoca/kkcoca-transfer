package io.kkcoca.transfer.definition;


import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;

/**
 * 数据转储同步定义测试。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class TransferObjectDefinitionTest {

    /** 注解定义应完整转换为运行期模型。 */
    @Test
    public void annotatedEntityShouldCreateRuntimeDefinition() {
        TransferObjectDefinition definition = TransferObjectDefinition.from(AnnotatedEntity.class);

        Assert.assertEquals("AnnotatedEntity", definition.getObjectType());
        Assert.assertEquals("TEST_SYNC_OBJECT", definition.getTableName());
        Assert.assertEquals(AnnotatedEntity.class, definition.getRecordClass());
        Assert.assertEquals(Arrays.asList(
                TransferObjectFilter.of("MODULE_TYPE", TransferFilterOperator.EQUAL, "1"),
                TransferObjectFilter.isNotNull("PROCESS_ID")), definition.getFilters());
        Assert.assertTrue(definition.isDuplicateKeyAsSuccess());
        Assert.assertTrue(definition.isSharedCleanCountIgnored());
        Assert.assertTrue(definition.isIndexLifecycleManaged());
        Assert.assertEquals(CleanMode.TABLE_SCHEDULED, definition.getCleanMode());
        Assert.assertEquals(3, definition.getCleanConcurrency());
        Assert.assertTrue(definition.isCleanByFilterColumn());
    }

    /** 缺少注解的实体应快速失败。 */
    @Test(expected = IllegalArgumentException.class)
    public void entityWithoutTransferObjectShouldFail() {
        TransferObjectDefinition.from(UnannotatedEntity.class);
    }

    /** 链式配置应返回新定义且不污染原定义。 */
    @Test
    public void definitionShouldReturnNewInstanceWhenAddingConfig() {
        TransferObjectDefinition origin = TransferObjectDefinition.of("ColSummary", "COL_SUMMARY", io.kkcoca.transfer.test.TestTransferRecord.class);

        TransferObjectDefinition changed = origin
                .addFilter(TransferObjectFilter.of("MODULE_TYPE", TransferFilterOperator.EQUAL, "1"))
                .withIndexLifecycleManaged();

        Assert.assertTrue(origin.getFilters().isEmpty());
        Assert.assertFalse(origin.isIndexLifecycleManaged());
        Assert.assertEquals(CleanMode.INLINE, origin.getCleanMode());
        Assert.assertEquals(1, origin.getCleanConcurrency());
        Assert.assertFalse(origin.isCleanByFilterColumn());
        Assert.assertEquals(1, changed.getFilters().size());
        Assert.assertTrue(changed.isIndexLifecycleManaged());
    }

    /** 过滤条件集合应不可变。 */
    @Test(expected = UnsupportedOperationException.class)
    public void filtersShouldBeUnmodifiable() {
        TransferObjectFilter filter = TransferObjectFilter.of("MODULE_TYPE", TransferFilterOperator.EQUAL, "1");
        TransferObjectDefinition definition = TransferObjectDefinition.of("ColSummary", "COL_SUMMARY", io.kkcoca.transfer.test.TestTransferRecord.class)
                .addFilter(filter);

        definition.getFilters().add(filter);
    }

    /** 测试注解实体。 */
    @TransferObject(objectType = "AnnotatedEntity", tableName = "TEST_SYNC_OBJECT",
            duplicateKeyAsSuccess = true, sharedCleanCountIgnored = true, indexLifecycleManaged = true,
            cleanMode = CleanMode.TABLE_SCHEDULED, cleanConcurrency = 3, cleanByFilterColumn = true,
            filters = {
                    @TransferObject.Filter(key = "MODULE_TYPE", operator = TransferFilterOperator.EQUAL, value = "1"),
                    @TransferObject.Filter(key = "PROCESS_ID", operator = TransferFilterOperator.IS_NOT_NULL)
            })
    private static class AnnotatedEntity extends io.kkcoca.transfer.definition.TransferRecord {
    }

    /** 测试未注解实体。 */
    private static class UnannotatedEntity extends io.kkcoca.transfer.definition.TransferRecord {
    }
}
