package io.kkcoca.transfer.definition;

import org.junit.Assert;
import org.junit.Test;

/**
 * 同步过滤条件测试。
 *
 * @author by AI.Coding
 * @date 2026-07-10
 */
public class TransferObjectFilterTest {

    /** 有值操作符应保留字段、操作符和值。 */
    @Test
    public void valueOperatorShouldKeepValue() {
        TransferObjectFilter filter = TransferObjectFilter.of("MODULE_TYPE", TransferFilterOperator.EQUAL, "1");

        Assert.assertEquals("MODULE_TYPE", filter.getKey());
        Assert.assertEquals(TransferFilterOperator.EQUAL, filter.getOperator());
        Assert.assertEquals("1", filter.getValue());
    }

    /** 非空操作符不应携带值。 */
    @Test
    public void isNotNullShouldNotKeepValue() {
        TransferObjectFilter filter = TransferObjectFilter.isNotNull("PROCESS_ID");

        Assert.assertEquals(TransferFilterOperator.IS_NOT_NULL, filter.getOperator());
        Assert.assertNull(filter.getValue());
    }

    /** 有值操作符缺少值时应快速失败。 */
    @Test(expected = IllegalArgumentException.class)
    public void valueOperatorWithoutValueShouldFail() {
        TransferObjectFilter.of("MODULE_TYPE", TransferFilterOperator.EQUAL, "");
    }

    /** 无值操作符携带值时应快速失败。 */
    @Test(expected = IllegalArgumentException.class)
    public void noValueOperatorWithValueShouldFail() {
        TransferObjectFilter.of("PROCESS_ID", TransferFilterOperator.IS_NOT_NULL, "unexpected");
    }
}
