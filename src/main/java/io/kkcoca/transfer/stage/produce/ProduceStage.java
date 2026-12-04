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
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.task.TransferProgressLogger;
import io.kkcoca.transfer.task.dto.ProduceResult;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 负责将转储请求物化为 INIT Task 和稳定 Batch 账本的生产阶段。
 *
 * @author by AI.Coding
 * @date 2026-08-26
 */
public class ProduceStage {

    private static final int DEFAULT_BATCH_SIZE = 500;

    private ControlService controlService;
    private RootIdsCodec rootIdsCodec;
    private TransferInstanceRegistry transferInstanceRegistry;
    private JdbcRootIdStreamer rootIdStreamer;
    private Integer defaultBatchSize = DEFAULT_BATCH_SIZE;

    public void setControlService(ControlService controlService) { this.controlService = controlService; }
    public void setRootIdsCodec(RootIdsCodec rootIdsCodec) { this.rootIdsCodec = rootIdsCodec; }
    public void setTransferInstanceRegistry(TransferInstanceRegistry registry) { this.transferInstanceRegistry = registry; }
    public void setRootIdStreamer(JdbcRootIdStreamer rootIdStreamer) { this.rootIdStreamer = rootIdStreamer; }
    public void setDefaultBatchSize(Integer defaultBatchSize) { this.defaultBatchSize = defaultBatchSize; }

    /**
     * 校验请求并创建 Task、Batch，最终将 Task 收敛到 READY 或 FAILED。
     *
     * @param request 转储请求
     * @return 生产结果
     */
    public ProduceResult produce(TransferRequest request) {
        if (request == null) {
            return ProduceResult.failure("转储任务请求不能为空");
        }
        if (!StringUtils.hasText(request.getTransferKey())) {
            return ProduceResult.failure("转储任务请求transferKey不能为空");
        }
        TransferInstance<?> instance = resolveInstance(request.getTransferKey());
        if (instance == null) {
            return ProduceResult.failure("未找到匹配的转储定义，transferKey=" + request.getTransferKey());
        }
        return produce(instance, request);
    }

    /** 根据已解析的转储定义执行流式根对象生产。 */
    private ProduceResult produce(TransferInstance<?> instance, TransferRequest request) {
        int batchSize = resolveBatchSize(request.getBatchSize());
        String rootIdSql;
        Map<String, Object> rootIdParameters;
        try {
            rootIdSql = instance.buildRootIdSql(request);
            rootIdParameters = safeParameters(instance.buildRootIdParameters(request));
        } catch (RuntimeException e) {
            return ProduceResult.failure("根对象范围构建失败：" + e.getMessage());
        }

        Long taskId = createTask(instance, request, rootIdParameters, batchSize);
        StreamingProduceContext context = new StreamingProduceContext(instance, batchSize, taskId);
        try {
            rootIdStreamer.stream(rootIdSql, rootIdParameters,
                    rootId -> handleRootId(context, rootId));
            return finishProduce(context);
        } catch (RuntimeException e) {
            recordProduceFailure(taskId, context.createdBatchIds, e.getMessage());
            return ProduceResult.failure(taskId, "批次生产失败：" + e.getMessage());
        }
    }

    private Map<String, Object> safeParameters(Map<String, Object> parameters) {
        return parameters == null ? Collections.<String, Object>emptyMap() : parameters;
    }

    private void handleRootId(StreamingProduceContext context, Long rootId) {
        if (rootId == null) {
            return;
        }
        context.currentRootIds.add(rootId);
        context.rootCount++;
        if (context.currentRootIds.size() >= context.batchSize) {
            flushCurrentBatch(context);
        }
    }

    private ProduceResult finishProduce(StreamingProduceContext context) {
        if (!CollectionUtils.isEmpty(context.currentRootIds)) {
            flushCurrentBatch(context);
        }
        if (context.rootCount == 0) {
            if (!controlService.updateTaskStatus(context.taskId, TaskStatus.INIT, TaskStatus.DONE, null)) {
                throw new IllegalStateException("空范围任务置为DONE失败");
            }
            // 空范围任务直接 DONE，输出空范围 Task 创建日志。
            TransferProgressLogger.logTaskCreatedEmpty(context.taskId);
            return ProduceResult.success(context.taskId, context.batchSize, 0, 0);
        }
        updateTaskTotalBatchCount(context.taskId, context.batchCount);
        if (!controlService.updateTaskStatus(context.taskId, TaskStatus.INIT, TaskStatus.READY, null)) {
            recordProduceFailure(context.taskId, context.createdBatchIds, "批次生产任务置为READY失败");
            return ProduceResult.failure(context.taskId, "批次生产任务置为READY失败");
        }
        // Task 和 Batch 账本生成完成后输出创建日志，rootObjectCount 和 totalBatchCount 来自生产结果。
        TransferProgressLogger.logTaskCreated(context.taskId, context.instance.key(),
                context.rootCount, context.batchCount, context.batchSize);
        return ProduceResult.success(context.taskId, context.batchSize, context.rootCount, context.batchCount);
    }

    private void flushCurrentBatch(StreamingProduceContext context) {
        List<Long> rootIds = new ArrayList<Long>(context.currentRootIds);
        BatchControl batch = createBatch(context.instance, context.taskId,
                ++context.batchCount, rootIds, context.batchSize);
        Long batchId = controlService.createBatch(batch);
        context.createdBatchIds.add(batchId);
        context.currentRootIds.clear();
    }

    private Long createTask(TransferInstance<?> instance, TransferRequest request,
            Map<String, Object> parameters, int batchSize) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        TransferObjectDefinition<?> rootDefinition = instance.rootDefinition();
        TaskControl task = new TaskControl();
        task.setTaskName(StringUtils.hasText(request.getTaskName())
                ? request.getTaskName() : rootDefinition.getObjectType() + "数据转储任务");
        task.setModule(instance.key());
        task.setRootTable(rootDefinition.getTableName());
        task.setRootObjectType(rootDefinition.getObjectType());
        task.setFilterCondition(createFilterCondition(parameters, batchSize));
        task.setTotalBatchCount(0);
        task.setSuccessBatchCount(0);
        task.setFailedBatchCount(0);
        task.setStatus(TaskStatus.INIT.name());
        task.setCreateTime(now);
        task.setUpdateTime(now);
        return controlService.createTask(task);
    }

    private void updateTaskTotalBatchCount(Long taskId, int batchCount) {
        if (!controlService.updateTaskTotalBatchCount(taskId, batchCount)) {
            throw new IllegalStateException("批次生产任务总批次数回写失败");
        }
    }

    private BatchControl createBatch(TransferInstance<?> instance, Long taskId, int batchNo,
            List<Long> rootIds, int batchSize) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        TransferObjectDefinition<?> rootDefinition = instance.rootDefinition();
        BatchControl batch = new BatchControl();
        batch.setTaskId(taskId);
        batch.setBatchNo(batchNo);
        batch.setModule(instance.key());
        batch.setRootTable(rootDefinition.getTableName());
        batch.setRootObjectType(rootDefinition.getObjectType());
        batch.setRootIds(rootIdsCodec.encode(rootIds));
        batch.setBatchSize(batchSize);
        batch.setStatus(BatchStatus.READY.name());
        batch.setRetryCount(0);
        batch.setCreateTime(now);
        batch.setUpdateTime(now);
        return batch;
    }

    private void recordProduceFailure(Long taskId, List<Long> createdBatchIds, String failReason) {
        for (Long batchId : createdBatchIds) {
            controlService.updateBatchStatus(batchId, BatchStatus.READY, BatchStatus.FAILED,
                    FailStage.BATCH_CREATE, failReason);
        }
        controlService.updateTaskStatus(taskId, TaskStatus.INIT, TaskStatus.FAILED, failReason);
    }

    private String createFilterCondition(Map<String, Object> parameters, int batchSize) {
        return "parameters=" + parameters + ",batchSize=" + batchSize;
    }

    private int resolveBatchSize(Integer requestBatchSize) {
        if (requestBatchSize != null && requestBatchSize > 0) {
            return requestBatchSize;
        }
        if (defaultBatchSize != null && defaultBatchSize > 0) {
            return defaultBatchSize;
        }
        return DEFAULT_BATCH_SIZE;
    }

    private TransferInstance<?> resolveInstance(String transferKey) {
        return transferInstanceRegistry == null ? null : transferInstanceRegistry.find(transferKey);
    }

    private static class StreamingProduceContext {
        private final TransferInstance<?> instance;
        private final int batchSize;
        private final Long taskId;
        private final List<Long> createdBatchIds = new ArrayList<Long>();
        private final List<Long> currentRootIds = new ArrayList<Long>();
        private int rootCount;
        private int batchCount;

        private StreamingProduceContext(TransferInstance<?> instance, int batchSize, Long taskId) {
            this.instance = instance;
            this.batchSize = batchSize;
            this.taskId = taskId;
        }
    }
}
