package io.kkcoca.transfer.stage.produce;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferRequest;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.task.dto.ProduceResult;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Task 生产阶段测试。
 *
 * @author by AI.Coding
 * @date 2026-05-07
 */
public class ProduceStageTest {

    /**
     * 未指定批次大小时应使用默认值。
     */
    @Test
    public void produceShouldUseDefaultBatchSizeWhenRequestSizeMissing() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(createIds(1201));
        StubControlService controlService = new StubControlService();
        ProduceStage service = createService(controlService, streamer);
        TransferRequest request = request();
        request.setTaskName("test");

        ProduceResult result = service.produce(request);

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(500, result.getBatchSize());
        Assert.assertEquals(1201, result.getRootCount());
        Assert.assertEquals(3, result.getBatchCount());
        Assert.assertEquals(3, controlService.getBatches().size());
        Assert.assertEquals("1,2,3", controlService.getBatches().get(0).getRootIds().substring(0, 5));
        Assert.assertEquals(Integer.valueOf(3), controlService.getTask().getTotalBatchCount());
        Assert.assertEquals(3, controlService.persistedTotalBatchCount);
    }

    /**
     * 请求批次大小应覆盖默认值。
     */
    @Test
    public void produceShouldUseRequestBatchSize() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(createIds(5));
        StubControlService controlService = new StubControlService();
        ProduceStage service = createService(controlService, streamer);
        TransferRequest request = request();
        request.setBatchSize(2);

        ProduceResult result = service.produce(request);

        Assert.assertEquals(2, result.getBatchSize());
        Assert.assertEquals(3, result.getBatchCount());
        Assert.assertEquals("1,2", controlService.getBatches().get(0).getRootIds());
        Assert.assertEquals("3,4", controlService.getBatches().get(1).getRootIds());
        Assert.assertEquals("5", controlService.getBatches().get(2).getRootIds());
    }

    /**
     * task 和 batch 应使用 Provider 元数据。
     */
    @Test
    public void produceShouldUseProviderMetadata() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(createIds(1));
        StubControlService controlService = new StubControlService();
        ProduceStage service = createService(controlService, streamer);

        ProduceResult result = service.produce(request());

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals("orders", controlService.getTask().getModule());
        Assert.assertEquals("ORDER_HEADER", controlService.getTask().getRootTable());
        Assert.assertEquals("OrderHeader", controlService.getTask().getRootObjectType());
        Assert.assertEquals("orders", controlService.getBatches().get(0).getModule());
        Assert.assertEquals("ORDER_HEADER", controlService.getBatches().get(0).getRootTable());
        Assert.assertEquals("OrderHeader", controlService.getBatches().get(0).getRootObjectType());
    }

    /**
     * 无根对象 ID 时不应创建不可执行批次。
     */
    @Test
    public void produceShouldNotCreateBatchWhenRootIdsEmpty() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(Collections.<Long>emptyList());
        StubControlService controlService = new StubControlService();
        ProduceStage service = createService(controlService, streamer);

        ProduceResult result = service.produce(request());

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(Long.valueOf(1L), result.getTaskId());
        Assert.assertEquals(TaskStatus.DONE, controlService.taskStatus);
        Assert.assertEquals(0, result.getRootCount());
        Assert.assertEquals(0, result.getBatchCount());
        Assert.assertTrue(controlService.getBatches().isEmpty());
    }

    @Test
    public void emptyTaskCompletionFailureMustNotBeReportedAsSuccess() {
        StubControlService controlService = new StubControlService();
        controlService.taskDoneUpdateResult = false;
        ProduceResult result = createService(controlService,
                new StubRootIdStreamer(Collections.<Long>emptyList())).produce(request());

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(TaskStatus.FAILED, controlService.taskStatus);
    }

    /**
     * 根 ID 流式查询异常时任务应记录失败。
     */
    @Test
    public void produceShouldMarkTaskFailedWhenRootQueryFails() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(createIds(5));
        streamer.throwOnQuery = true;
        StubControlService controlService = new StubControlService();
        ProduceStage service = createService(controlService, streamer);

        ProduceResult result = service.produce(request());

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(Long.valueOf(1L), result.getTaskId());
        Assert.assertEquals(TaskStatus.FAILED, controlService.taskStatus);
        Assert.assertTrue(controlService.getBatches().isEmpty());
    }

    /**
     * 流式查询中途失败时应阻止已创建批次继续调度。
     */
    @Test
    public void produceShouldMarkCreatedBatchesFailedWhenStreamFailsAfterBatchCreated() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(createIds(5));
        streamer.throwAfterHandledCount = 2;
        StubControlService controlService = new StubControlService();
        ProduceStage service = createService(controlService, streamer);
        TransferRequest request = request();
        request.setBatchSize(2);

        ProduceResult result = service.produce(request);

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(1, controlService.getBatches().size());
        Assert.assertEquals(1, controlService.failedBatchIds.size());
        Assert.assertEquals(FailStage.BATCH_CREATE, controlService.failedBatchStage);
        Assert.assertEquals(TaskStatus.FAILED, controlService.taskStatus);
    }

    /**
     * 批次生产任务置 READY 失败时应阻止已创建批次继续调度。
     */
    @Test
    public void produceShouldMarkBatchesFailedWhenTaskReadyUpdateFails() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(createIds(5));
        StubControlService controlService = new StubControlService();
        controlService.taskReadyUpdateResult = false;
        ProduceStage service = createService(controlService, streamer);
        TransferRequest request = request();
        request.setBatchSize(2);

        ProduceResult result = service.produce(request);

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(3, controlService.getBatches().size());
        Assert.assertEquals(3, controlService.failedBatchIds.size());
        Assert.assertEquals(TaskStatus.FAILED, controlService.taskStatus);
    }

    /**
     * 批次创建失败时任务应标记失败并阻止已创建批次继续调度。
     */
    @Test
    public void produceShouldMarkTaskFailedWhenBatchCreateFails() {
        StubRootIdStreamer streamer = new StubRootIdStreamer(createIds(5));
        StubControlService controlService = new StubControlService();
        controlService.throwOnBatchIndex = 2;
        ProduceStage service = createService(controlService, streamer);
        TransferRequest request = request();
        request.setBatchSize(2);

        ProduceResult result = service.produce(request);

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(Long.valueOf(1L), result.getTaskId());
        Assert.assertEquals(TaskStatus.FAILED, controlService.taskStatus);
        Assert.assertEquals(1, controlService.failedBatchIds.size());
    }

    /** 请求必须明确指定代码级转储定义。 */
    @Test
    public void produceShouldRejectMissingOrUnknownTransferKey() {
        ProduceStage service = createService(new StubControlService(),
                new StubRootIdStreamer(createIds(1)));

        Assert.assertTrue(service.produce(new TransferRequest()).hasFailure());
        TransferRequest unknown = new TransferRequest();
        unknown.setTransferKey("unknown");
        Assert.assertTrue(service.produce(unknown).hasFailure());
    }

    /**
     * 创建 Task 生产阶段。
     *
     * @param controlService 控制账本服务
     * @param streamer 根 ID 流式读取器
     * @return Task 生产阶段
     */
    private ProduceStage createService(StubControlService controlService, JdbcRootIdStreamer streamer) {
        ProduceStage service = new ProduceStage();
        service.setControlService(controlService);
        service.setRootIdsCodec(new RootIdsCodec());
        service.setTransferInstanceRegistry(new TransferInstanceRegistry(
                Collections.singletonList(transferInstance())));
        service.setRootIdStreamer(streamer);
        service.setDefaultBatchSize(500);
        return service;
    }

    private TransferRequest request() {
        TransferRequest request = new TransferRequest();
        request.setTransferKey("orders");
        return request;
    }

    private TransferInstance transferInstance() {
        TransferObjectDefinition root = TransferObjectDefinition.of("OrderHeader", "ORDER_HEADER", TestRoot.class);
        return new TransferInstance() {
            @Override public String key() { return "orders"; }
            @Override public TransferObjectDefinition rootDefinition() { return root; }
            @Override public TransferObjectRelation definitionRelation() {
                return TransferObjectRelation.relation(root);
            }
        };
    }

    /**
     * 创建连续 ID 集合。
     *
     * @param count ID 数量
     * @return ID 集合
     */
    private List<Long> createIds(int count) {
        List<Long> ids = new ArrayList<Long>();
        for (long index = 1L; index <= count; index++) {
            ids.add(index);
        }
        return ids;
    }

    /** 根 ID 流式读取测试桩。 */
    private static class StubRootIdStreamer extends JdbcRootIdStreamer {
        private final List<Long> ids;
        private boolean throwOnQuery;
        private int throwAfterHandledCount;

        private StubRootIdStreamer(List<Long> ids) {
            super(new DriverManagerDataSource());
            this.ids = ids;
        }

        @Override
        public void stream(String sql, Map<String, Object> parameters, Consumer<Long> handler) {
            if (throwOnQuery) {
                throw new IllegalStateException("根ID查询失败");
            }
            int handledCount = 0;
            for (Long id : ids) {
                handler.accept(id);
                handledCount++;
                if (throwAfterHandledCount > 0 && handledCount >= throwAfterHandledCount) {
                    // 模拟 JDBC 流读取过程中断，验证已创建 batch 的失败处理。
                    throw new IllegalStateException("根ID流读取失败");
                }
            }
        }
    }

    private static class TestRoot extends TransferRecord { }

    /**
     * 控制账本服务桩。
     */
    private static class StubControlService implements ControlService {
        private TaskControl task;
        private final List<BatchControl> batches = new ArrayList<BatchControl>();
        private final List<Long> failedBatchIds = new ArrayList<Long>();
        private int throwOnBatchIndex;
        private boolean taskReadyUpdateResult = true;
        private boolean taskDoneUpdateResult = true;
        private TaskStatus taskStatus;
        private FailStage failedBatchStage;
        private int persistedTotalBatchCount;

        /**
         * 获取任务控制记录。
         *
         * @return 任务控制记录
         */
        private TaskControl getTask() { return task; }

        /**
         * 获取批次控制记录。
         *
         * @return 批次控制记录
         */
        private List<BatchControl> getBatches() { return batches; }

        @Override
        public Long createTask(TaskControl task) { this.task = task; return 1L; }

        @Override
        public Long createBatch(BatchControl batch) {
            if (throwOnBatchIndex > 0 && batches.size() + 1 == throwOnBatchIndex) {
                throw new IllegalStateException("批次创建失败");
            }
            batches.add(batch);
            return (long) batches.size();
        }

        @Override
        public Long createItem(io.kkcoca.transfer.control.entity.ItemControl item) { return null; }

        @Override
        public boolean updateTaskStatus(Long taskId, io.kkcoca.transfer.control.enums.TaskStatus fromStatus, io.kkcoca.transfer.control.enums.TaskStatus toStatus, String failReason) {
            this.taskStatus = toStatus;
            if (TaskStatus.DONE.equals(toStatus)) return taskDoneUpdateResult;
            return !TaskStatus.READY.equals(toStatus) || taskReadyUpdateResult;
        }

        @Override
        public boolean updateTaskTotalBatchCount(Long taskId, int totalBatchCount) {
            // 批次数必须通过账本服务持久化，避免只改测试桩内存对象。
            this.persistedTotalBatchCount = totalBatchCount;
            this.task.setTotalBatchCount(totalBatchCount);
            return true;
        }

        @Override
        public boolean updateTaskSuccessBatchCount(Long taskId, int count) { return false; }

        @Override
        public boolean updateTaskFailedBatchCount(Long taskId, int count) { return false; }

        /** {@inheritDoc} */
        @Override
        public boolean reconcileTaskBatchCounts(Long taskId, int expectedSuccessBatchCount,
                int expectedFailedBatchCount, int successBatchCount, int failedBatchCount) {
            return false;
        }

        @Override
        public boolean updateBatchStatus(Long batchId, io.kkcoca.transfer.control.enums.BatchStatus fromStatus, io.kkcoca.transfer.control.enums.BatchStatus toStatus, io.kkcoca.transfer.control.enums.FailStage failStage, String failReason) {
            if (BatchStatus.FAILED.equals(toStatus)) {
                failedBatchIds.add(batchId);
                failedBatchStage = failStage;
            }
            return true;
        }

        @Override
        public boolean updateBatchStatusByOwner(Long batchId, String workerId, java.sql.Timestamp claimTime, io.kkcoca.transfer.control.enums.BatchStatus fromStatus, io.kkcoca.transfer.control.enums.BatchStatus toStatus, io.kkcoca.transfer.control.enums.FailStage failStage, String failReason) { return false; }

        @Override
        public io.kkcoca.transfer.control.entity.TaskControl getTask(Long taskId) { return null; }

        @Override
        public BatchControl getBatch(Long batchId) { return null; }

        @Override
        public java.util.List<BatchControl> listBatches(Long taskId) { return null; }

        @Override
        public java.util.List<BatchControl> listBatches(Long taskId, io.kkcoca.transfer.control.enums.BatchStatus status) { return null; }

        @Override
        public java.util.List<BatchControl> listClaimCandidates(Long taskId, java.sql.Timestamp runningTimeoutBefore, int maxRetryCount, int limit) { return null; }
        @Override
        public java.util.List<BatchControl> listExecutableClaimCandidates(Long taskId, int maxRetryCount, int limit) { return null; }

        @Override
        public java.util.List<TaskControl> listExecutableTasks(int maxRetryCount, int limit) { return java.util.Collections.emptyList(); }

        @Override
        public java.util.List<TaskControl> listExecutableTasks(java.sql.Timestamp runningTimeoutBefore,
                int maxRetryCount, int limit) { return listExecutableTasks(maxRetryCount, limit); }
        /** {@inheritDoc} */
        @Override
        public boolean hasActiveBatches() { return false; }
        /** {@inheritDoc} */
        @Override public boolean hasRunningSyncBatches() { return false; }
        /** {@inheritDoc} */
        @Override public boolean touchBatchHeartbeatByOwner(Long batchId, String workerId,
                java.sql.Timestamp claimTime,
                io.kkcoca.transfer.control.enums.BatchStatus ownerStatus) {
            return false;
        }

        @Override
        public boolean retryFailedBatchToReady(Long batchId, int maxRetryCount) { return false; }

        @Override
        public boolean claimFailedBatchForRetry(Long batchId,
                io.kkcoca.transfer.control.enums.FailStage failStage,
                io.kkcoca.transfer.control.enums.BatchStatus resumeStatus,
                String workerId, java.sql.Timestamp claimTime, int maxRetryCount) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖失败批次领取");
        }

        @Override
        public boolean claimReadyBatch(Long batchId, String workerId, java.sql.Timestamp claimTime) { return false; }
        @Override public boolean claimResumableBatch(Long batchId, io.kkcoca.transfer.control.enums.BatchStatus status, String workerId, java.sql.Timestamp claimTime, java.sql.Timestamp updateTimeoutBefore) { return false; }

        @Override
        public boolean markTimedOutRunningBatchFailed(Long batchId, String workerId,
                java.sql.Timestamp claimTime, java.sql.Timestamp runningTimeoutBefore) { return false; }

        @Override
        public java.util.List<BatchControl> listTimedOutCleaningBatches(
                java.sql.Timestamp cleaningTimeoutBefore, int limit) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖Clean超时恢复");
        }

        @Override
        public boolean markTimedOutCleaningBatchFailed(Long batchId,
                java.sql.Timestamp cleaningTimeoutBefore) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖Clean超时恢复");
        }

        @Override
        public java.util.List<BatchControl> listCleanableBatches(int maxRetryCount, int limit) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖Clean调度");
        }

        @Override
        public java.util.List<Long> listCleanableTaskIds(int maxRetryCount, int limit) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖Clean调度");
        }

        @Override
        public java.util.List<BatchControl> listCleanableBatches(Long taskId,
                int maxRetryCount, int limit) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖Clean调度");
        }

        @Override
        public boolean claimBatchForClean(Long batchId, String workerId,
                java.sql.Timestamp claimTime, int maxRetryCount) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖Clean调度");
        }

        @Override
        public java.util.List<io.kkcoca.transfer.control.entity.ItemControl> listItems(Long batchId) { return null; }

        @Override
        public java.util.List<io.kkcoca.transfer.control.entity.ItemControl> listItems(Long batchId, String objectType) { return null; }

        @Override
        public boolean updateItemSyncResult(Long itemId, int readCount, int writeCount, io.kkcoca.transfer.control.enums.ItemSyncStatus syncStatus, String failReason) { return false; }

        @Override
        public boolean updateItemVerifyResult(Long itemId, io.kkcoca.transfer.control.enums.ItemVerifyStatus verifyStatus, String verifyMessage) { return false; }

        @Override
        public boolean updateItemCleanResult(Long itemId, int cleanCount, io.kkcoca.transfer.control.enums.ItemCleanStatus cleanStatus, String failReason) { return false; }

        @Override
        public boolean updateItemCleanResultByOwner(Long itemId, Long batchId, String workerId,
                java.sql.Timestamp claimTime,
                io.kkcoca.transfer.control.enums.BatchStatus ownerStatus, int cleanCount,
                io.kkcoca.transfer.control.enums.ItemCleanStatus cleanStatus,
                String failReason) { return false; }

        @Override
        public boolean updateItemCleanProgress(Long itemId, int expectedOffset, int cleanOffset,
                int cleanCount,
                io.kkcoca.transfer.control.enums.ItemCleanStatus cleanStatus,
                String failReason) {
            throw new UnsupportedOperationException("ProduceStage测试不覆盖Clean进度");
        }
    }
}
