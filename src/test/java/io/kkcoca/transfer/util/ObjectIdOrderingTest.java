package io.kkcoca.transfer.util;

import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.test.TestTransferRecord;
import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** 业务对象 ID 排序工具测试。 */
public class ObjectIdOrderingTest {

    /** UUID Long 应按有符号数值排序，并保留重复值和原集合顺序。 */
    @Test
    public void idsShouldUseSignedNumericOrderWithoutMutatingInput() {
        List<Long> objectIds = Arrays.asList(20L, -2L, 3L, -10L, 3L);

        String encoded = ObjectIdOrdering.encodeSortedIds(objectIds);

        Assert.assertEquals("-10,-2,3,3,20", encoded);
        Assert.assertEquals(Arrays.asList(20L, -2L, 3L, -10L, 3L), objectIds);
    }

    /** Writer记录应在副本中按ID排序，不改变Reader原始记录集合。 */
    @Test
    public void recordsShouldBeSortedInCopyWithoutMutatingInput() {
        TestTransferRecord positive = summary(20L);
        TestTransferRecord negative = summary(-10L);
        TestTransferRecord middle = summary(3L);
        List<TestTransferRecord> records = Arrays.asList(positive, negative, middle);

        List<TransferRecord> ordered = ObjectIdOrdering.sortedRecordsCopy(records);

        Assert.assertEquals(Arrays.asList(-10L, 3L, 20L), idsOf(ordered));
        Assert.assertEquals(Arrays.asList(20L, -10L, 3L), idsOf(records));
    }

    /** 即使只有一条记录，空业务ID也必须在进入Writer前暴露。 */
    @Test(expected = IllegalArgumentException.class)
    public void singleRecordWithoutIdShouldBeRejected() {
        ObjectIdOrdering.sortedRecordsCopy(Arrays.asList(new TestTransferRecord()));
    }

    private TestTransferRecord summary(Long id) {
        TestTransferRecord summary = new TestTransferRecord();
        summary.setId(id);
        return summary;
    }

    private List<Long> idsOf(List<? extends TransferRecord> records) {
        return records.stream().map(TransferRecord::getId).collect(Collectors.toList());
    }
}
