package io.kkcoca.transfer.stage.sync;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashSet;

/**
 * 数据转储同步请求测试。
 *
 * @author by AI.Coding
 * @date 2026-05-25
 */
public class SyncRequestTest {

    /**
     * 同步请求应保留批次、过滤字段和值集合。
     */
    @Test
    public void requestShouldKeepBatchPropertyAndIds() {
        SyncRequest request = SyncRequest.of(1001L, "OBJECT_ID",
                new LinkedHashSet<Long>(Arrays.asList(11L, 12L, 11L)));

        Assert.assertEquals(Long.valueOf(1001L), request.getBatchId());
        Assert.assertEquals("OBJECT_ID", request.getFilterColumn());
        Assert.assertEquals(new LinkedHashSet<Long>(Arrays.asList(11L, 12L)), request.getIds());
    }

    /**
     * 外部集合修改不能影响同步请求内部范围。
     */
    @Test
    public void requestShouldCopyIds() {
        LinkedHashSet<Long> ids = new LinkedHashSet<Long>(Arrays.asList(1L, 2L));
        SyncRequest request = SyncRequest.of(1001L, "ID", ids);

        ids.add(3L);

        Assert.assertEquals(new LinkedHashSet<Long>(Arrays.asList(1L, 2L)), request.getIds());
    }

    /**
     * 空 ID 集合应保留为空集合，后续 Sync 用于阻断全表同步。
     */
    @Test
    public void emptyIdsShouldRemainEmpty() {
        SyncRequest request = SyncRequest.of(1001L, "ID", null);

        Assert.assertTrue(request.getIds().isEmpty());
    }

    /**
     * 字符串过滤值应保留在通用过滤值集合。
     */
    @Test
    public void requestShouldKeepStringValues() {
        SyncRequest request = SyncRequest.ofValues(1001L, "PROCESS_ID",
                new LinkedHashSet<String>(Arrays.asList("abc", "def", "abc")));

        Assert.assertEquals(new LinkedHashSet<Object>(Arrays.<Object>asList("abc", "def")), request.getValues());
        Assert.assertTrue(request.getIds().isEmpty());
    }
}
