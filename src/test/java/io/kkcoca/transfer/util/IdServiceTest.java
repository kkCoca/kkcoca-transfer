package io.kkcoca.transfer.util;

import io.kkcoca.transfer.control.exception.ControlException;
import org.junit.Assert;
import org.junit.Test;

import java.lang.reflect.Field;

/**
 * 控制记录 ID 生成器测试，覆盖 workerNo 边界、单调递增与时钟回拨。
 *
 * @author by AI.Coding
 * @date 2026-05-07
 */
public class IdServiceTest {

    /** 时间戳左移位数（与 IdService 保持一致）。 */
    private static final int TIMESTAMP_SHIFT = 22;

    /**
     * 未配置 workerId 时不允许生成 ID。
     */
    @Test(expected = ControlException.class)
    public void nextIdShouldRejectMissingWorkerId() {
        IdService generator = new IdService();

        generator.nextTaskId();
    }

    /**
     * 配置 workerId 后应生成单调递增 ID。
     */
    @Test
    public void nextIdShouldGenerateIdWhenWorkerIdConfigured() {
        IdService generator = new IdService();
        generator.setWorkerNo(1L);

        Long firstId = generator.nextTaskId();
        Long secondId = generator.nextTaskId();

        Assert.assertNotNull(firstId);
        Assert.assertTrue(secondId > firstId);
    }

    /**
     * 非法 workerNo 应被拒绝。
     */
    @Test(expected = ControlException.class)
    public void setWorkerNoShouldRejectInvalidWorkerNo() {
        IdService generator = new IdService();

        generator.setWorkerNo(1024L);
    }

    /**
     * workerNo 边界值 0 应被接受。
     */
    @Test
    public void setWorkerNoShouldAcceptZero() {
        IdService generator = new IdService();
        generator.setWorkerNo(0L);

        Long id = generator.nextTaskId();

        Assert.assertNotNull(id);
    }

    /**
     * workerNo 边界值 1023 应被接受。
     */
    @Test
    public void setWorkerNoShouldAcceptUpperBound() {
        IdService generator = new IdService();
        generator.setWorkerNo(1023L);

        Long id = generator.nextTaskId();

        Assert.assertNotNull(id);
    }

    /**
     * 负数 workerNo 应被拒绝。
     */
    @Test(expected = ControlException.class)
    public void setWorkerNoShouldRejectNegative() {
        IdService generator = new IdService();

        generator.setWorkerNo(-1L);
    }

    /**
     * null workerNo 应被拒绝。
     */
    @Test(expected = ControlException.class)
    public void setWorkerNoShouldRejectNull() {
        IdService generator = new IdService();

        generator.setWorkerNo(null);
    }

    /**
     * 时钟回拨时应使用上次时间戳，不产生比上次更小的 ID。
     * <p>反射设置 lastTimestamp 为未来时间模拟回拨：当前时间小于 lastTimestamp 时，
     * 实现应将 currentTime 提升到 lastTimestamp，保证 ID 单调不回退。</p>
     *
     * @throws Exception 反射失败时抛出
     */
    @Test
    public void nextIdShouldNotRollbackWhenClockMovesBackward() throws Exception {
        IdService generator = new IdService();
        generator.setWorkerNo(1L);
        long futureTimestamp = System.currentTimeMillis() + 10000L;
        setLastTimestamp(generator, futureTimestamp);

        Long id = generator.nextId();

        long extractedTimestamp = id.longValue() >>> TIMESTAMP_SHIFT;
        Assert.assertTrue("时钟回拨后应使用 lastTimestamp(" + futureTimestamp + "), 实际时间戳: " + extractedTimestamp,
                extractedTimestamp >= futureTimestamp);
    }

    /**
     * 时钟回拨后连续生成 ID 应保持单调递增。
     *
     * @throws Exception 反射失败时抛出
     */
    @Test
    public void nextIdShouldStayMonotonicAfterClockRollback() throws Exception {
        IdService generator = new IdService();
        generator.setWorkerNo(1L);
        long futureTimestamp = System.currentTimeMillis() + 5000L;
        setLastTimestamp(generator, futureTimestamp);

        Long firstId = generator.nextId();
        Long secondId = generator.nextId();

        Assert.assertTrue("回拨后 ID 应单调递增", secondId > firstId);
    }

    /**
     * nextTaskId 与 nextBatchId 应等价调用 nextId。
     */
    @Test
    public void nextTaskIdAndNextBatchIdShouldBothGenerateId() {
        IdService generator = new IdService();
        generator.setWorkerNo(1L);

        Long taskId = generator.nextTaskId();
        Long batchId = generator.nextBatchId();

        Assert.assertNotNull(taskId);
        Assert.assertNotNull(batchId);
        Assert.assertTrue(batchId > taskId);
    }

    /**
     * 通过反射设置 lastTimestamp 字段模拟时钟回拨。
     *
     * @param generator ID 生成器
     * @param timestamp 上次时间戳
     * @throws Exception 反射失败时抛出
     */
    private void setLastTimestamp(IdService generator, long timestamp) throws Exception {
        Field field = IdService.class.getDeclaredField("lastTimestamp");
        field.setAccessible(true);
        field.setLong(generator, timestamp);
    }

}
