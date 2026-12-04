package io.kkcoca.transfer.task;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.ItemSyncStatus;
import io.kkcoca.transfer.control.enums.ItemVerifyStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TransferProgressLogger 日志格式化单元测试，验证所有日志方法的字段顺序和内容。
 *
 * @author by AI.Coding
 * @date 2026-09-10
 */
class TransferProgressLoggerTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(TransferProgressLogger.class);
        appender = new ListAppender<ILoggingEvent>();
        appender.setContext(logger.getLoggerContext());
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        appender.stop();
    }

    /** 获取最后一条日志消息。 */
    private String lastMessage() {
        List<ILoggingEvent> events = appender.list;
        return events.isEmpty() ? "" : events.get(events.size() - 1).getFormattedMessage();
    }

    /** 获取指定索引的日志消息。 */
    private String message(int index) {
        return appender.list.get(index).getFormattedMessage();
    }

    // ==================== Task 创建日志 ====================

    @Test
    void shouldLogTaskCreatedWithFullFields() {
        TransferProgressLogger.logTaskCreated(1001L, "collaboration", 39, 4, 10);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Task创建完成，taskId=1001, module=collaboration, "
                + "rootObjectCount=39, totalBatchCount=4, batchSize=10"), msg);
    }

    @Test
    void shouldLogTaskCreatedEmptyWithDoneStatus() {
        TransferProgressLogger.logTaskCreatedEmpty(1002L);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Task创建完成，taskId=1002, rootObjectCount=0, "
                + "totalBatchCount=0, status=DONE"), msg);
    }

    // ==================== Batch 开始日志 ====================

    @Test
    void shouldLogBatchStartedWithStageSync() {
        TransferProgressLogger.logBatchStarted(1001L, 2001L, 1, 4, 10);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Batch开始执行，taskId=1001, batchId=2001, batchNo=1, "
                + "totalBatchCount=4, rootObjectCount=10, stage=SYNC"), msg);
    }

    // ==================== Sync 阶段完成日志 ====================

    @Test
    void shouldLogSyncStageCompletedWithCounts() {
        List<ItemControl> items = Arrays.asList(
                createItem(1, 50, 50, ItemSyncStatus.SUCCESS, ItemVerifyStatus.NOT_VERIFIED, ItemCleanStatus.NOT_CLEANED),
                createItem(2, 56, 56, ItemSyncStatus.SUCCESS, ItemVerifyStatus.NOT_VERIFIED, ItemCleanStatus.NOT_CLEANED)
        );
        TransferProgressLogger.logStageCompleted(1001L, 2001L,
                TransferProgressLogger.STAGE_SYNC, "SUCCESS", items, 500L);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Batch阶段完成，taskId=1001, batchId=2001, stage=SYNC, status=SUCCESS, "
                + "itemCount=2, readCount=106, writeCount=106, failedCount=0, elapsedMs=500"), msg);
    }

    @Test
    void shouldLogSyncStageCompletedWithFailedItems() {
        List<ItemControl> items = Arrays.asList(
                createItem(1, 50, 50, ItemSyncStatus.SUCCESS, ItemVerifyStatus.NOT_VERIFIED, ItemCleanStatus.NOT_CLEANED),
                createItem(2, 0, 0, ItemSyncStatus.FAILED, ItemVerifyStatus.NOT_VERIFIED, ItemCleanStatus.NOT_CLEANED)
        );
        TransferProgressLogger.logStageCompleted(1001L, 2001L,
                TransferProgressLogger.STAGE_SYNC, "SUCCESS", items, 300L);
        String msg = lastMessage();
        assertTrue(msg.contains("failedCount=1"), msg);
    }

    // ==================== Verify 阶段完成日志 ====================

    @Test
    void shouldLogVerifyStageCompletedWithPassedStatus() {
        List<ItemControl> items = Arrays.asList(
                createItem(1, 50, 50, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.NOT_CLEANED),
                createItem(2, 56, 56, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.NOT_CLEANED)
        );
        TransferProgressLogger.logStageCompleted(1001L, 2001L,
                TransferProgressLogger.STAGE_VERIFY, "PASSED", items, 100L);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Batch阶段完成，taskId=1001, batchId=2001, stage=VERIFY, status=PASSED, "
                + "itemCount=2, verifyPassedCount=2, verifyFailedCount=0, elapsedMs=100"), msg);
    }

    // ==================== Clean 阶段完成日志 ====================

    @Test
    void shouldLogCleanStageCompletedWithCleanedAndSkipped() {
        List<ItemControl> items = Arrays.asList(
                createItem(1, 50, 50, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.CLEANED),
                createItem(2, 0, 0, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.SKIPPED)
        );
        // 设置清理数量
        items.get(0).setCleanCount(106);
        TransferProgressLogger.logStageCompleted(1001L, 2001L,
                TransferProgressLogger.STAGE_CLEAN, "SUCCESS", items, 200L);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Batch阶段完成，taskId=1001, batchId=2001, stage=CLEAN, status=SUCCESS, "
                + "cleanedItemCount=1, skippedItemCount=1, cleanCount=106, failedCount=0, elapsedMs=200"), msg);
    }

    @Test
    void shouldLogCleanStageSkippedWithCleanDisabled() {
        TransferProgressLogger.logStageSkipped(1001L, 2001L,
                TransferProgressLogger.STAGE_CLEAN, "CLEAN_DISABLED");
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Batch阶段跳过，taskId=1001, batchId=2001, stage=CLEAN, "
                + "status=SKIPPED, reason=CLEAN_DISABLED"), msg);
    }

    // ==================== 阶段失败日志 ====================

    @Test
    void shouldLogStageFailedWithRetryAndReason() {
        TransferProgressLogger.logStageFailed(1001L, 2001L,
                TransferProgressLogger.STAGE_SYNC, 2, 1, "连接超时");
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Batch阶段失败，taskId=1001, batchId=2001, stage=SYNC, status=FAILED, "
                + "failedCount=2, retryCount=1, reason=连接超时"), msg);
    }

    // ==================== Batch 完成日志 ====================

    @Test
    void shouldLogBatchCompletedWithAggregateStatuses() {
        BatchControl batch = createBatch(2001L, 1001L, 1, "DONE");
        List<ItemControl> items = Arrays.asList(
                createItem(1, 50, 50, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.CLEANED),
                createItem(2, 56, 56, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.CLEANED)
        );
        items.get(0).setCleanCount(50);
        items.get(1).setCleanCount(56);
        TransferProgressLogger.logBatchCompleted(batch, items, 1000L);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Batch执行完成，taskId=1001, batchId=2001, batchNo=1, "
                + "syncStatus=SUCCESS, verifyStatus=PASSED, cleanStatus=CLEANED, "
                + "readCount=106, writeCount=106, cleanCount=106, "
                + "status=DONE, elapsedMs=1000"), msg);
    }

    @Test
    void shouldLogBatchCompletedWithFailureFields() {
        BatchControl batch = createBatch(2002L, 1001L, 2, "FAILED");
        batch.setFailStage("SYNC");
        batch.setFailReason("连接超时");
        batch.setRetryCount(1);
        List<ItemControl> items = Collections.singletonList(
                createItem(1, 0, 0, ItemSyncStatus.FAILED, ItemVerifyStatus.NOT_VERIFIED, ItemCleanStatus.NOT_CLEANED)
        );
        TransferProgressLogger.logBatchCompleted(batch, items, 500L);
        String msg = lastMessage();
        assertTrue(msg.contains("status=FAILED"), msg);
        assertTrue(msg.contains("failStage=SYNC"), msg);
        assertTrue(msg.contains("failReason=连接超时"), msg);
        assertTrue(msg.contains("retryCount=1"), msg);
    }

    @Test
    void shouldLogBatchCompletedWithAllSkippedCleanStatus() {
        BatchControl batch = createBatch(2003L, 1001L, 3, "DONE");
        List<ItemControl> items = Collections.singletonList(
                createItem(1, 50, 50, ItemSyncStatus.SUCCESS, ItemVerifyStatus.PASSED, ItemCleanStatus.SKIPPED)
        );
        TransferProgressLogger.logBatchCompleted(batch, items, 300L);
        String msg = lastMessage();
        assertTrue(msg.contains("cleanStatus=SKIPPED"), msg);
    }

    // ==================== Task 进度日志 ====================

    @Test
    void shouldLogTaskProgressWithPercentage() {
        TransferProgress snapshot = new TransferProgress(4, 1, 0, 106, 106, 106);
        TransferProgressLogger.logTaskProgress(1001L, snapshot);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Task进度，taskId=1001, completedBatchCount=1, totalBatchCount=4, "
                + "successBatchCount=1, failedBatchCount=0, progress=25%, "
                + "readCount=106, writeCount=106, cleanCount=106"), msg);
    }

    @Test
    void shouldLogTaskProgressAtFullCompletion() {
        TransferProgress snapshot = new TransferProgress(4, 4, 0, 424, 424, 424);
        TransferProgressLogger.logTaskProgress(1001L, snapshot);
        String msg = lastMessage();
        assertTrue(msg.contains("progress=100%"), msg);
    }

    // ==================== Task 完成日志 ====================

    @Test
    void shouldLogTaskCompletedWithAllCounts() {
        TransferProgressLogger.logTaskCompleted(1001L, "DONE", 4, 4, 0,
                424, 424, 424, 5000L);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Task执行完成，taskId=1001, status=DONE, totalBatchCount=4, "
                + "successBatchCount=4, failedBatchCount=0, "
                + "readCount=424, writeCount=424, cleanCount=424, elapsedMs=5000"), msg);
    }

    @Test
    void shouldLogTaskCompletedEmptyWithEmptyScopeReason() {
        TransferProgressLogger.logTaskCompletedEmpty(1002L);
        String msg = lastMessage();
        assertTrue(msg.startsWith("转储Task执行完成，taskId=1002, status=DONE, totalBatchCount=0, "
                + "successBatchCount=0, failedBatchCount=0, reason=EMPTY_SCOPE"), msg);
    }

    // ==================== 字段顺序验证 ====================

    @Test
    void shouldEnforceTaskIdBeforeBatchIdInStageLog() {
        TransferProgressLogger.logStageCompleted(1001L, 2001L,
                TransferProgressLogger.STAGE_SYNC, "SUCCESS", Collections.emptyList(), 0L);
        String msg = lastMessage();
        int taskIdPos = msg.indexOf("taskId=1001");
        int batchIdPos = msg.indexOf("batchId=2001");
        assertTrue(taskIdPos < batchIdPos, "taskId must appear before batchId");
    }

    @Test
    void shouldEnforceStatusBeforeElapsedMsInStageLog() {
        TransferProgressLogger.logStageCompleted(1001L, 2001L,
                TransferProgressLogger.STAGE_SYNC, "SUCCESS", Collections.emptyList(), 999L);
        String msg = lastMessage();
        int statusPos = msg.indexOf("status=SUCCESS");
        int elapsedPos = msg.indexOf("elapsedMs=999");
        assertTrue(statusPos < elapsedPos, "status must appear before elapsedMs");
    }

    // ==================== 辅助方法 ====================

    /** 创建带完整状态的 ItemControl。 */
    private ItemControl createItem(long id, int readCount, int writeCount,
            ItemSyncStatus syncStatus, ItemVerifyStatus verifyStatus, ItemCleanStatus cleanStatus) {
        ItemControl item = new ItemControl();
        item.setId(id);
        item.setReadCount(readCount);
        item.setWriteCount(writeCount);
        item.setSyncStatus(syncStatus.name());
        item.setVerifyStatus(verifyStatus.name());
        item.setCleanStatus(cleanStatus.name());
        return item;
    }

    /** 创建 BatchControl。 */
    private BatchControl createBatch(long batchId, long taskId, int batchNo, String status) {
        BatchControl batch = new BatchControl();
        batch.setId(batchId);
        batch.setTaskId(taskId);
        batch.setBatchNo(batchNo);
        batch.setStatus(status);
        return batch;
    }
}
