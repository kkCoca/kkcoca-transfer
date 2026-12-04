package io.kkcoca.transfer.control.service;

import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.dao.ItemControlDao;
import io.kkcoca.transfer.control.dao.TaskControlDao;
import io.kkcoca.transfer.control.entity.BatchControl;
import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/**
 * 控制账本任务计数测试。
 *
 * @author by AI.Coding
 * @date 2026-05-14
 */
public class ControlServiceTaskCountTest {

    /**
     * 控制服务应委托 DAO 递增任务批次数。
     */
    @Test
    public void serviceShouldIncreaseTaskBatchCount() {
        StubTaskControlDao taskDao = new StubTaskControlDao();
        ControlServiceImpl service = createService(taskDao, new StubBatchControlDao());

        Assert.assertTrue(service.updateTaskSuccessBatchCount(1L, 2));
        Assert.assertTrue(service.updateTaskFailedBatchCount(1L, 3));

        Assert.assertEquals(2, taskDao.successCount);
        Assert.assertEquals(3, taskDao.failedCount);
    }

    /**
     * 控制服务应委托 DAO 绝对对账任务批次数。
     */
    @Test
    public void serviceShouldReconcileTaskBatchCounts() {
        StubTaskControlDao taskDao = new StubTaskControlDao();
        ControlServiceImpl service = createService(taskDao, new StubBatchControlDao());

        Assert.assertTrue(service.reconcileTaskBatchCounts(1L, 0, 0, 4, 1));

        Assert.assertEquals(0, taskDao.expectedSuccessCount);
        Assert.assertEquals(0, taskDao.expectedFailedCount);
        Assert.assertEquals(4, taskDao.successCount);
        Assert.assertEquals(1, taskDao.failedCount);
    }

    /**
     * 控制服务应按 batchId 查询批次。
     */
    @Test
    public void serviceShouldGetBatchById() {
        StubBatchControlDao batchDao = new StubBatchControlDao();
        BatchControl batch = new BatchControl();
        batch.setId(10L);
        batchDao.batch = batch;
        ControlServiceImpl service = createService(new StubTaskControlDao(), batchDao);

        Assert.assertSame(batch, service.getBatch(10L));
    }

    /**
     * 控制服务应使用轻量批次汇总查询。
     */
    @Test
    public void serviceShouldListBatchSummaries() {
        StubBatchControlDao batchDao = new StubBatchControlDao();
        BatchControl batch = new BatchControl();
        batch.setStatus("DONE");
        batchDao.batchSummaries = Arrays.asList(batch);
        ControlServiceImpl service = createService(new StubTaskControlDao(), batchDao);

        List<BatchControl> summaries = service.listBatchSummaries(1L);

        Assert.assertSame(batchDao.batchSummaries, summaries);
        Assert.assertEquals(Long.valueOf(1L), batchDao.summaryTaskId);
    }

    /**
     * 创建控制服务实现。
     *
     * @param taskDao 任务 DAO
     * @param batchDao 批次 DAO
     * @return 控制服务实现
     */
    private ControlServiceImpl createService(StubTaskControlDao taskDao, StubBatchControlDao batchDao) {
        ControlServiceImpl service = new ControlServiceImpl();
        service.setTaskControlDao(taskDao);
        service.setBatchControlDao(batchDao);
        service.setItemControlDao(new ItemControlDao());
        return service;
    }

    /** 任务 DAO 测试桩。 */
    private static class StubTaskControlDao extends TaskControlDao {
        /** 成功批次数。 */
        private int successCount;
        /** 失败批次数。 */
        private int failedCount;
        /** 预期旧成功批次数。 */
        private int expectedSuccessCount;
        /** 预期旧失败批次数。 */
        private int expectedFailedCount;
        /** {@inheritDoc} */
        @Override
        public boolean increaseSuccessBatchCount(Long taskId, int count) { this.successCount = count; return true; }
        /** {@inheritDoc} */
        @Override
        public boolean increaseFailedBatchCount(Long taskId, int count) { this.failedCount = count; return true; }
        /** {@inheritDoc} */
        @Override
        public boolean updateBatchCounts(Long taskId, int expectedSuccessBatchCount,
                int expectedFailedBatchCount, int successBatchCount, int failedBatchCount) {
            this.expectedSuccessCount = expectedSuccessBatchCount;
            this.expectedFailedCount = expectedFailedBatchCount;
            this.successCount = successBatchCount;
            this.failedCount = failedBatchCount;
            return true;
        }
    }

    /** 批次 DAO 测试桩。 */
    private static class StubBatchControlDao extends BatchControlDao {
        /** 批次控制记录。 */
        private BatchControl batch;
        /** 批次汇总字段。 */
        private List<BatchControl> batchSummaries;
        /** 汇总查询任务 ID。 */
        private Long summaryTaskId;
        /** {@inheritDoc} */
        @Override
        public BatchControl get(Long batchId) { return batch; }
        /** {@inheritDoc} */
        @Override
        public List<BatchControl> listSummaryByTaskId(Long taskId) {
            summaryTaskId = taskId;
            return batchSummaries;
        }
    }
}
