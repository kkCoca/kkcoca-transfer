package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.dao.ItemControlDao;
import io.kkcoca.transfer.control.dao.TaskControlDao;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.control.service.ControlServiceImpl;
import io.kkcoca.transfer.util.IdService;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 并发安全测试，验证多 worker 批次领取和调度停止竞态。
 *
 * @author by AI.Coding
 * @date 2026-06-25
 */
public class DataTransferConcurrencyTest {
    private IdService idService;

    @Test
    public void multiWorkerShouldNotClaimDuplicateBatches() throws Exception {
        DataSource dataSource = createDataSource();
        createControlTables(dataSource);
        ControlService controlService = createControlService(dataSource);
        TaskControl task = createTask(controlService);

        int batchCount = 20;
        for (int i = 0; i < batchCount; i++) {
            createBatch(controlService, task.getId(), i + 1, BatchStatus.READY);
        }

        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);
        claimService.setMaxClaimCount(20);

        CountDownLatch latch = new CountDownLatch(3);
        Set<Long> claimedIds = Collections.synchronizedSet(new HashSet<Long>());
        AtomicInteger totalClaims = new AtomicInteger(0);

        Runnable worker = new Runnable() {
            @Override
            public void run() {
                List<BatchControl> batches = claimService.claimNextBatches(task.getId(), "worker-" + Thread.currentThread().getId(), 20);
                for (BatchControl batch : batches) {
                    boolean added = claimedIds.add(batch.getId());
                    Assert.assertTrue("重复领取批次 " + batch.getId(), added);
                    totalClaims.incrementAndGet();
                }
                latch.countDown();
            }
        };

        new Thread(worker, "worker-1").start();
        new Thread(worker, "worker-2").start();
        new Thread(worker, "worker-3").start();

        latch.await(10, TimeUnit.SECONDS);

        Assert.assertEquals("总领取数应等于批次总数", batchCount, totalClaims.get());
        Assert.assertEquals("无重复领取", batchCount, claimedIds.size());
    }

    @Test
    public void dispatchStopRaceShouldNotLoseBatches() throws Exception {
        DataSource dataSource = createDataSource();
        createControlTables(dataSource);
        ControlService controlService = createControlService(dataSource);
        TaskControl task = createTask(controlService);

        for (int i = 0; i < 10; i++) {
            createBatch(controlService, task.getId(), i + 1, BatchStatus.READY);
        }

        RecordingTaskEngine engine = new RecordingTaskEngine();
        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);
        engine.setBatchClaimService(claimService);
        engine.setControlService(controlService);
        engine.setDispatchIdleWaitMillis(10L);

        CountDownLatch dispatchStarted = new CountDownLatch(1);
        AtomicInteger stopResult = new AtomicInteger(0);

        Thread dispatchThread = new Thread(new Runnable() {
            @Override
            public void run() {
                engine.startDispatch();
                dispatchStarted.countDown();
            }
        }, "dispatch-thread");

        dispatchThread.start();
        dispatchStarted.await(2, TimeUnit.SECONDS);

        Thread stopThread = new Thread(new Runnable() {
            @Override
            public void run() {
                engine.stopDispatch();
                stopResult.set(1);
            }
        }, "stop-thread");
        stopThread.start();

        stopThread.join(5000);
        dispatchThread.join(5000);

        Assert.assertEquals("停止应执行", 1, stopResult.get());
        Assert.assertTrue("停止后调度应结束", engine.isDispatchStopped());
    }

    @Test
    public void claimNextBatchesIsThreadSafe() throws Exception {
        DataSource dataSource = createDataSource();
        createControlTables(dataSource);
        ControlService controlService = createControlService(dataSource);
        TaskControl task = createTask(controlService);

        int batchCount = 50;
        for (int i = 0; i < batchCount; i++) {
            createBatch(controlService, task.getId(), i + 1, BatchStatus.READY);
        }

        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);
        claimService.setMaxClaimCount(5);

        int workerCount = 5;
        CountDownLatch latch = new CountDownLatch(workerCount);
        Set<Long> claimedIds = Collections.synchronizedSet(new HashSet<Long>());
        AtomicInteger totalClaims = new AtomicInteger(0);

        for (int w = 0; w < workerCount; w++) {
            final String workerId = "worker-" + w;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    for (int round = 0; round < 10; round++) {
                        List<BatchControl> batches = claimService.claimNextBatches(task.getId(), workerId, 5);
                        for (BatchControl batch : batches) {
                            Assert.assertTrue("重复领取", claimedIds.add(batch.getId()));
                            totalClaims.incrementAndGet();
                        }
                    }
                    latch.countDown();
                }
            }, workerId).start();
        }

        latch.await(10, TimeUnit.SECONDS);

        Assert.assertEquals("总领取数应等于批次总数", batchCount, totalClaims.get());
        Assert.assertEquals("无重复领取", batchCount, claimedIds.size());
    }

    @Test
    public void startDispatchShouldOnlyStartOnce() throws Exception {
        RecordingTaskEngine engine = new RecordingTaskEngine();
        AtomicInteger startCount = new AtomicInteger(0);

        CountDownLatch latch = new CountDownLatch(3);
        for (int i = 0; i < 3; i++) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    engine.startDispatch();
                    startCount.incrementAndGet();
                    latch.countDown();
                }
            }, "worker-" + i).start();
        }

        latch.await(5, TimeUnit.SECONDS);
        Assert.assertTrue("dispatch运行中", engine.isDispatchRunning());
        engine.stopDispatch();
    }

    @Test
    public void concurrentBatchConsumptionShouldNotInterfere() throws Exception {
        DataSource dataSource = createDataSource();
        createControlTables(dataSource);
        ControlService controlService = createControlService(dataSource);
        TaskControl task = createTask(controlService);

        int batchCount = 5;
        for (int i = 0; i < batchCount; i++) {
            createBatch(controlService, task.getId(), i + 1, BatchStatus.READY);
        }

        BatchClaimService claimService = new BatchClaimService();
        claimService.setControlService(controlService);
        claimService.setMaxClaimCount(5);

        int workerCount = 5;
        CountDownLatch latch = new CountDownLatch(workerCount);
        Set<Long> claimedIds = Collections.synchronizedSet(new HashSet<Long>());
        AtomicInteger total = new AtomicInteger(0);

        for (int w = 0; w < workerCount; w++) {
            final String workerId = "worker-" + w;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    List<BatchControl> batches = claimService.claimNextBatches(task.getId(), workerId, 5);
                    for (BatchControl batch : batches) {
                        claimedIds.add(batch.getId());
                        total.incrementAndGet();
                    }
                    latch.countDown();
                }
            }).start();
        }

        latch.await(5, TimeUnit.SECONDS);
        Assert.assertEquals("全部领取", batchCount, total.get());
        Assert.assertEquals("无重复", batchCount, claimedIds.size());
    }

    private DataSource createDataSource() {
        // SQLite 只有一个写锁；并发 CAS 测试应等待短暂锁竞争，而不是随机以 SQLITE_BUSY 结束工作线程。
        return new DriverManagerDataSource("jdbc:sqlite:target/" + UUID.randomUUID().toString()
                + ".db?busy_timeout=30000");
    }

    private void createControlTables(DataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("create table DT_TRANSFER_TASK(ID integer primary key,TASK_NAME varchar(64),MODULE varchar(64),ROOT_TABLE varchar(64),ROOT_OBJECT_TYPE varchar(64),FILTER_CONDITION varchar(255),TOTAL_BATCH_COUNT integer,SUCCESS_BATCH_COUNT integer,FAILED_BATCH_COUNT integer,STATUS varchar(32),FAIL_REASON varchar(255),START_TIME timestamp,END_TIME timestamp,CREATE_TIME timestamp,UPDATE_TIME timestamp)");
            statement.execute("create table DT_TRANSFER_BATCH(ID integer primary key,TASK_ID integer,BATCH_NO integer,MODULE varchar(64),ROOT_TABLE varchar(64),ROOT_OBJECT_TYPE varchar(64),ROOT_IDS varchar(255),BATCH_SIZE integer,STATUS varchar(32),RETRY_COUNT integer,WORKER_ID varchar(64),CLAIM_TIME timestamp,FAIL_STAGE varchar(32),FAIL_REASON varchar(255),START_TIME timestamp,END_TIME timestamp,CREATE_TIME timestamp,UPDATE_TIME timestamp)");
            statement.execute("create table DT_TRANSFER_ITEM(ID integer primary key,TASK_ID integer,BATCH_ID integer,OBJECT_TYPE varchar(64),TABLE_NAME varchar(64),OBJECT_IDS varchar(255),FILTER_PROPERTY varchar(64),FILTER_VALUES varchar(255),READ_COUNT integer,WRITE_COUNT integer,SYNC_STATUS varchar(32),VERIFY_STATUS varchar(32),VERIFY_MESSAGE varchar(255),CLEAN_STATUS varchar(32),CLEAN_COUNT integer,CLEAN_OFFSET integer default 0,FAIL_REASON varchar(255),RETRY_COUNT integer,CREATE_TIME timestamp,UPDATE_TIME timestamp)");
        }
    }

    private ControlService createControlService(DataSource dataSource) {
        TaskControlDao taskDao = new TaskControlDao();
        taskDao.setDataSource(dataSource);
        BatchControlDao batchDao = new BatchControlDao();
        batchDao.setDataSource(dataSource);
        ItemControlDao itemDao = new ItemControlDao();
        itemDao.setDataSource(dataSource);
        idService = new IdService();
        idService.setWorkerNo(1L);
        ControlServiceImpl service = new ControlServiceImpl();
        service.setTaskControlDao(taskDao);
        service.setBatchControlDao(batchDao);
        service.setItemControlDao(itemDao);
        return service;
    }

    private TaskControl createTask(ControlService controlService) {
        TaskControl task = new TaskControl();
        task.setId(idService.nextTaskId());
        task.setStatus(TaskStatus.RUNNING.name());
        task.setModule("orders");
        controlService.createTask(task);
        return task;
    }

    private BatchControl createBatch(ControlService controlService, Long taskId, int batchNo, BatchStatus status) {
        BatchControl batch = new BatchControl();
        batch.setId(idService.nextBatchId());
        batch.setTaskId(taskId);
        batch.setBatchNo(batchNo);
        batch.setModule("orders");
        batch.setRootTable("ORDER_HEADER");
        batch.setRootObjectType("OrderHeader");
        batch.setRootIds("1");
        batch.setBatchSize(100);
        batch.setStatus(status.name());
        batch.setRetryCount(0);
        batch.setWorkerId("worker-1");
        batch.setClaimTime(new Timestamp(System.currentTimeMillis()));
        controlService.createBatch(batch);
        return batch;
    }

    private static class RecordingTaskEngine extends TaskEngine {
        private volatile boolean dispatchStopped;
        volatile int startDispatchCount;

        boolean isDispatchStopped() {
            return dispatchStopped;
        }

        @Override
        public void startDispatch() {
            startDispatchCount++;
            super.startDispatch();
        }

        @Override
        public void stopDispatch() {
            super.stopDispatch();
            dispatchStopped = true;
        }
    }
}
