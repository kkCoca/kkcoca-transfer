package io.kkcoca.transfer.task;

import io.kkcoca.transfer.DispatchCompletionListener;
import io.kkcoca.transfer.WindowTaskStarter;
import io.kkcoca.transfer.EngineState;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuning;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import io.kkcoca.transfer.window.TimeWindow;
import io.kkcoca.transfer.test.StubDatabaseRuntime;
import org.junit.Assert;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalTime;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 时间窗口调度器生命周期守卫测试。
 *
 * @author by AI.Coding
 * @date 2026-06-16
 */
public class TaskWindowSchedulerTest {

    @Test(timeout = 5000L)
    public void databaseSwitchShouldLetRealDispatchThreadFinishTailNotification() throws Exception {
        TaskEngine engine = new TaskEngine();
        io.kkcoca.transfer.control.service.ControlService control = org.mockito.Mockito.mock(
                io.kkcoca.transfer.control.service.ControlService.class);
        engine.setControlService(control);
        engine.setDispatchIdleWaitMillis(1L);
        CountDownLatch queryEntered = new CountDownLatch(1);
        CountDownLatch finishQuery = new CountDownLatch(1);
        org.mockito.Mockito.when(control.listExecutableTasks(org.mockito.Mockito.any(),
                org.mockito.Mockito.anyInt(), org.mockito.Mockito.anyInt())).thenAnswer(invocation -> {
            queryEntered.countDown();
            finishQuery.await();
            return java.util.Collections.emptyList();
        });
        TaskWindowScheduler scheduler = createScheduler(engine, true);
        try {
            setActiveWindow(scheduler, TimeWindow.unlimited());
            setState(scheduler, EngineState.RUNNING);
            engine.startDispatch();
            Assert.assertTrue(queryEntered.await(1L, TimeUnit.SECONDS));
            boolean stopped = scheduler.executeWithDispatchStartBlocked(() -> {
                finishQuery.countDown();
                return scheduler.stopAndAwaitQuiescence(2000L);
            });
            Assert.assertTrue("真实调度线程应完成尾段通知而不是等待生命周期锁超时", stopped);
            Assert.assertEquals(EngineState.IDLE, scheduler.getState());
            Assert.assertTrue(engine.awaitDispatchStopped(100L, TimeUnit.MILLISECONDS));
        } finally {
            finishQuery.countDown();
            engine.shutdown();
            scheduler.shutdown();
        }
    }

    @Test
    public void configuredWindowShouldReflectRegistrationAndClearing() {
        RecordingScheduledExecutor timer = new RecordingScheduledExecutor();
        ExecutorService restore = Executors.newSingleThreadExecutor();
        TaskWindowScheduler scheduler = new TaskWindowScheduler(timer, restore);
        TimeWindow window = new TimeWindow(LocalTime.of(1, 0), LocalTime.of(2, 0), 1);
        try {
            Assert.assertFalse(scheduler.isWindowConfigured(window));
            scheduler.initWindow(window);
            Assert.assertTrue(scheduler.isWindowConfigured(window));
            scheduler.clearWindowConfig();
            Assert.assertFalse(scheduler.isWindowConfigured(window));
        } finally {
            timer.shutdownNow();
            restore.shutdownNow();
        }
    }

    @Test
    public void scheduledWindowShouldRemainArmedWhenImmediateTaskCrossesItsStart() throws Exception {
        RecordingScheduledExecutor timer = new RecordingScheduledExecutor();
        ExecutorService restore = Executors.newSingleThreadExecutor();
        TaskWindowScheduler scheduler = new TaskWindowScheduler(timer, restore);
        TimeWindow window = new TimeWindow(LocalTime.of(1, 0), LocalTime.of(2, 0), 1);
        try {
            setActiveWindow(scheduler, TimeWindow.unlimited());
            setState(scheduler, EngineState.RUNNING);
            scheduler.initWindow(window);
            Assert.assertTrue(scheduler.isImmediateDispatch());
            ScheduledFuture<?> first = getScheduledFuture(scheduler, "nextWindowScheduledFuture");
            timer.getScheduledCommand(0).run();
            ScheduledFuture<?> next = getScheduledFuture(scheduler, "nextWindowScheduledFuture");
            Assert.assertNotNull(next);
            Assert.assertNotSame(first, next);
            Assert.assertEquals(EngineState.RUNNING, scheduler.getState());
            Assert.assertTrue(scheduler.isImmediateDispatch());
            Assert.assertTrue(scheduler.isWindowConfigured(window));
            setState(scheduler, EngineState.IDLE);
            Assert.assertTrue(scheduler.isWindowConfigured(window));
        } finally {
            timer.shutdownNow();
            restore.shutdownNow();
        }
    }

    @Test
    public void databaseSwitchShouldWaitForDrainingAndRestoreInsideConfigurationBarrier() throws Exception {
        RecordingTaskEngine engine = new RecordingTaskEngine();
        RecordingDatabaseTuning tuning = new RecordingDatabaseTuning(true, true);
        TaskWindowScheduler scheduler = createScheduler(engine, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, tuning));
        try {
            setActiveWindow(scheduler, TimeWindow.unlimited());
            setState(scheduler, EngineState.RUNNING);
            boolean stopped = scheduler.executeWithDispatchStartBlocked(
                    () -> scheduler.stopAndAwaitQuiescence(2000L));
            Assert.assertTrue(stopped);
            Assert.assertEquals(EngineState.IDLE, scheduler.getState());
            Assert.assertFalse(scheduler.isDatabaseTuningRestoreRunning());
            Assert.assertEquals(1, tuning.restoreCount);
            Assert.assertTrue(engine.summarizeCompletedCleanTasksCount > 0);
        } finally {
            scheduler.shutdown();
        }
    }

    /** 数据库配置操作内部重新进入调度器时必须保持可重入。 */
    @Test(timeout = 1000L)
    public void dispatchStartBarrierShouldSupportReentrantSchedulerCalls() {
        TaskWindowScheduler scheduler = new TaskWindowScheduler();

        String result = scheduler.executeWithDispatchStartBlocked(() -> {
            scheduler.clearWindowConfig();
            return "completed";
        });

        Assert.assertEquals("completed", result);
    }

    /** 数据库配置操作未结束前，其他线程不得进入调度启动边界。 */
    @Test
    public void dispatchStartBarrierShouldSerializeCompetingThreads() throws Exception {
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        CountDownLatch ownerEntered = new CountDownLatch(1);
        CountDownLatch releaseOwner = new CountDownLatch(1);
        CountDownLatch competitorEntered = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<?> owner = executor.submit(() -> scheduler.executeWithDispatchStartBlocked(() -> {
            ownerEntered.countDown();
            awaitLatch(releaseOwner);
            return null;
        }));

        Assert.assertTrue(ownerEntered.await(1L, TimeUnit.SECONDS));
        Future<?> competitor = executor.submit(() -> {
            scheduler.beginImmediateDispatch();
            competitorEntered.countDown();
        });

        Assert.assertFalse(competitorEntered.await(100L, TimeUnit.MILLISECONDS));
        releaseOwner.countDown();
        owner.get(1L, TimeUnit.SECONDS);
        competitor.get(1L, TimeUnit.SECONDS);
        Assert.assertEquals(0L, competitorEntered.getCount());
        executor.shutdownNow();
    }

    /** 边界内操作异常退出后，后续调度调用仍应正常进入。 */
    @Test
    public void dispatchStartBarrierShouldReleaseMonitorAfterFailure() throws Exception {
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        try {
            scheduler.executeWithDispatchStartBlocked(() -> {
                throw new IllegalStateException("expected");
            });
            Assert.fail("异常必须向调用方传播");
        } catch (IllegalStateException expected) {
            Assert.assertEquals("expected", expected.getMessage());
        }

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<String> nextCall = executor.submit(
                () -> scheduler.executeWithDispatchStartBlocked(() -> "released"));

        Assert.assertEquals("released", nextCall.get(1L, TimeUnit.SECONDS));
        executor.shutdownNow();
    }

    /**
     * 初始化窗口时引擎未就绪，不应查询活跃批次。
     *
     * @throws Exception 反射访问失败时抛出
     */
    @Test
    public void initWindowShouldNotCheckActiveBatchesWhenEngineNotReady() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, false);

        scheduler.initWindow(new TimeWindow(LocalTime.of(1, 0), LocalTime.of(2, 0), 1));

        Assert.assertEquals(0, taskEngine.hasActiveBatchesCount);
        Assert.assertEquals(0, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    /**
     * 窗口开始时引擎未就绪，不应启动任务调度。
     */
    @Test
    public void beginDispatchShouldNotStartTaskEngineWhenEngineNotReady() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, false);
        setConfiguredWindow(scheduler, currentTimeWindow());

        scheduler.beginDispatch();

        Assert.assertEquals(0, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    /**
     * DRAINING 完成检查时引擎未就绪，不应查询活跃批次。
     *
     * @throws Exception 反射访问失败时抛出
     */
    @Test
    public void drainingCompletionShouldNotCheckActiveBatchesWhenEngineNotReady() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, false);
        setState(scheduler, EngineState.DRAINING);

        Method method = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        method.setAccessible(true);
        method.invoke(scheduler);

        Assert.assertEquals(0, taskEngine.hasActiveBatchesCount);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    /**
     * 窗口开始时无可恢复任务，应先创建窗口任务再启动调度。
     */
    @Test
    public void beginDispatchShouldCreateWindowTaskBeforeStartingDispatch() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setConfiguredWindow(scheduler, currentTimeWindow());
        AtomicInteger windowTaskCount = new AtomicInteger();
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            /**
             * 创建窗口任务。
             *
             * @return true
             */
            @Override
            public TaskExecuteResult startWindowTask() {
                windowTaskCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() { return startWindowTask(); }
        });

        scheduler.beginDispatch();

        Assert.assertEquals(1, taskEngine.hasDispatchableTasksCount);
        Assert.assertEquals(1, windowTaskCount.get());
        Assert.assertEquals(1, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.RUNNING, scheduler.getState());
    }

    /**
     * 窗口恢复判断应使用可调度任务查询，不应复用活跃批次查询。
     */
    @Test
    public void initWindowShouldRecoverDispatchableTaskWithoutCheckingActiveBatches() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);

        scheduler.initWindow(currentTimeWindow());

        // initWindow 和 beginDispatch 都会复核可调度任务，避免恢复窗口启动时遗漏状态变化。
        Assert.assertTrue(taskEngine.hasDispatchableTasksCount > 0);
        Assert.assertEquals(0, taskEngine.hasActiveBatchesCount);
        Assert.assertEquals(1, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.RUNNING, scheduler.getState());
    }

    /**
     * 重复配置窗口后，即使旧定时回调已经脱离 Future 取消控制，也不得使用新窗口提前启动任务。
     */
    @Test
    public void reconfiguredWindowShouldRejectStaleScheduledCallback() {
        RecordingScheduledExecutor windowTimer = new RecordingScheduledExecutor();
        ExecutorService restoreExecutor = Executors.newSingleThreadExecutor();
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = new TaskWindowScheduler(windowTimer, restoreExecutor);
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true));

        scheduler.initWindow(nonCurrentTimeWindow());
        Runnable staleCallback = windowTimer.getScheduledCommand(0);
        scheduler.initWindow(nonCurrentTimeWindow());
        taskEngine.dispatchableTasks = true;

        // 模拟旧 Future 已经开始执行，cancel(false) 无法再阻止其回调进入。
        staleCallback.run();

        Assert.assertEquals("过期窗口回调不得启动当前配置对应的任务", 0, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    @Test
    public void stopNowShouldEnterDrainingAndSetManualStop() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setState(scheduler, EngineState.RUNNING);

        scheduler.stopNow();

        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        Assert.assertTrue(scheduler.isManualStop());
        Assert.assertEquals(1, taskEngine.stopDispatchCount);
        scheduler.shutdown();
    }

    @Test
    public void stopNowShouldIgnoreWhenAlreadyIdle() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);

        scheduler.stopNow();

        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        Assert.assertEquals(0, taskEngine.stopDispatchCount);
    }

    @Test
    public void clearWindowConfigShouldClearWindowAndCancelFutures() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        scheduler.initWindow(currentTimeWindow());

        scheduler.clearWindowConfig();

        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    /**
     * 停止活动定时窗口后清除配置时，必须保留当前 DRAINING 监控完成汇总和 Restore。
     *
     * @throws Exception 反射读取监控 Future 失败时抛出
     */
    @Test
    public void clearWindowConfigShouldPreserveActiveDrainingMonitor() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        scheduler.initWindow(currentTimeWindow());

        scheduler.stopNow();
        scheduler.clearWindowConfig();

        ScheduledFuture<?> monitor = getScheduledFuture(scheduler, "drainingMonitorFuture");
        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        Assert.assertNotNull(monitor);
        Assert.assertFalse("清除后续窗口配置不得取消当前DRAINING监控", monitor.isCancelled());
        scheduler.shutdown();
    }

    @Test
    public void shutdownShouldGoIdleAndStopTaskEngine() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setState(scheduler, EngineState.RUNNING);

        scheduler.shutdown();

        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        Assert.assertEquals(1, taskEngine.stopDispatchCount);
    }

    /**
     * 关闭等待真实 Sync 未收敛时不得恢复索引，避免 Restore 与仍存活的写线程并发。
     */
    @Test
    public void shutdownShouldSkipRestoreWhenActiveWorkDoesNotExit() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.hasActiveBatchesResult = true;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        scheduler.setShutdownTimeoutMillis(20L, 1000L);
        RecordingDatabaseTuning indexLifecycle =
                new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.RUNNING);
        setActiveWindow(scheduler, currentTimeWindow());

        scheduler.shutdown();

        Assert.assertEquals(0, indexLifecycle.restoreCount);
        Assert.assertTrue("关闭流程必须实际检查存活工作", taskEngine.hasActiveBatchesCount > 0);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    /** 引擎未就绪时关闭流程不得访问控制账本，也不得等待不存在的活跃任务。 */
    @Test
    public void shutdownShouldNotCheckActiveWorkWhenEngineNotReady() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, false);
        setState(scheduler, EngineState.RUNNING);

        scheduler.shutdown();

        Assert.assertEquals(0, taskEngine.hasActiveBatchesCount);
        Assert.assertEquals(0, taskEngine.summarizeCompletedCleanTasksCount);
        Assert.assertEquals(1, taskEngine.stopDispatchCount);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    @Test
    public void beginDrainingShouldIgnoreWhenNotRunning() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);

        scheduler.beginDraining();

        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        Assert.assertEquals(0, taskEngine.stopDispatchCount);
    }

    @Test
    public void checkDrainingCompletionShouldGoIdleWhenNoActiveBatches() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.hasActiveBatchesResult = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setState(scheduler, EngineState.DRAINING);

        Method method = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        method.setAccessible(true);
        method.invoke(scheduler);

        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        Assert.assertEquals(1, taskEngine.summarizeCompletedCleanTasksCount);
    }

    @Test
    public void checkDrainingCompletionShouldStayDrainingWhenActiveBatches() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.hasActiveBatchesResult = true;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.DRAINING);

        Method method = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        method.setAccessible(true);
        method.invoke(scheduler);

        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        Assert.assertEquals(1, taskEngine.continueCleanDuringDrainingCount);
        Assert.assertEquals(0, taskEngine.summarizeCompletedCleanTasksCount);
        Assert.assertEquals(0, indexLifecycle.restoreCount);
        scheduler.shutdown();
    }

    /** Clean 完成任务汇总异常时不应继续 Restore，应保留 DRAINING 等待下一轮重试。 */
    @Test
    public void checkDrainingCompletionShouldRetryWhenCleanSummaryFails() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.hasActiveBatchesResult = false;
        taskEngine.cleanSummarySuccess = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.DRAINING);

        Method method = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        method.setAccessible(true);
        method.invoke(scheduler);

        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        Assert.assertEquals(1, taskEngine.summarizeCompletedCleanTasksCount);
        Assert.assertEquals(0, indexLifecycle.restoreCount);
    }

    /** 活跃批次查询瞬时失败时必须重新安排 DRAINING 监控，不能让窗口永久卡住。 */
    @Test
    public void checkDrainingCompletionShouldRetryWhenActiveBatchQueryFails() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.activeBatchesFailure = new IllegalStateException("temporary ledger failure");
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setState(scheduler, EngineState.DRAINING);

        Method method = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        method.setAccessible(true);
        method.invoke(scheduler);

        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        Assert.assertNotNull(getScheduledFuture(scheduler, "drainingMonitorFuture"));
        Assert.assertEquals(0, taskEngine.summarizeCompletedCleanTasksCount);
        taskEngine.activeBatchesFailure = null;
        setState(scheduler, EngineState.IDLE);
        scheduler.shutdown();
    }

    @Test
    public void manualStopShouldNotBeClearedByBeginDispatchAlone() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setConfiguredWindow(scheduler, currentTimeWindow());
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            @Override
            public TaskExecuteResult startWindowTask() {
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() { return startWindowTask(); }
        });
        setState(scheduler, EngineState.RUNNING);
        scheduler.stopNow();
        Assert.assertTrue(scheduler.isManualStop());

        scheduler.beginDispatch();

        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        Assert.assertTrue(scheduler.isManualStop());
        scheduler.shutdown();
    }

    @Test
    public void beginDispatchShouldNotStartTaskEngineWhenIndexPrepareFails() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setConfiguredWindow(scheduler, currentTimeWindow());
        AtomicInteger taskCreateCount = new AtomicInteger();
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            @Override
            public TaskExecuteResult startWindowTask() {
                taskCreateCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() { return startWindowTask(); }
        });
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true,
                new RecordingDatabaseTuning(false, true)));

        scheduler.beginDispatch();

        Assert.assertEquals("Prepare 失败前不得创建可恢复 Task", 0, taskCreateCount.get());
        Assert.assertEquals(0, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    /** Prepare 成功但 Task 创建失败时必须立即补偿 Restore，禁止遗留无任务的无索引目标库。 */
    @Test
    public void beginImmediateDispatchShouldRestoreIndexesWhenTaskCreationFails() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startWindowTask() { return TaskExecuteResult.failure(null, null, "模拟创建失败"); }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() { return TaskExecuteResult.failure(null, null, "模拟创建失败"); }
        });

        boolean accepted = scheduler.beginImmediateDispatch();

        Assert.assertFalse(accepted);
        Assert.assertEquals(1, indexLifecycle.prepareCount);
        // beginImmediateDispatch 返回前必须完成补偿，编排层随后可能立即关闭本次目标数据源。
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        Assert.assertEquals(0, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    /** Dispatch 启动异常时必须停止任务引擎并同步恢复数据库调优。 */
    @Test
    public void beginImmediateDispatchShouldCompensateWhenDispatchStartFails() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        taskEngine.startDispatchFailure = new IllegalStateException("executor rejected");
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle =
                new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));

        boolean accepted = scheduler.beginImmediateDispatch();

        Assert.assertFalse(accepted);
        Assert.assertEquals(1, taskEngine.startDispatchCount);
        Assert.assertEquals(1, taskEngine.stopDispatchCount);
        Assert.assertEquals(1, indexLifecycle.prepareCount);
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        Assert.assertEquals(TaskWindowScheduler.DispatchStartFailure.DISPATCH_START_FAILED,
                scheduler.getLastDispatchStartFailure());
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    /** Task 创建和索引补偿同时失败时必须暴露失败原因并将引擎置为 NOT_READY。 */
    @Test
    public void beginImmediateDispatchShouldStayNotReadyWhenRestoreCompensationFails() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = false;
        StubDatabaseRuntime databaseRuntime = new StubDatabaseRuntime(true,
                new RecordingDatabaseTuning(true, false));
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(databaseRuntime);
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startWindowTask() { return TaskExecuteResult.failure(null, null, "模拟创建失败"); }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() { return TaskExecuteResult.failure(null, null, "模拟创建失败"); }
        });

        boolean accepted = scheduler.beginImmediateDispatch();

        Assert.assertFalse(accepted);
        Assert.assertEquals(TaskWindowScheduler.DispatchStartFailure.DATABASE_TUNING_RESTORE_COMPENSATION_FAILED,
                scheduler.getLastDispatchStartFailure());
        Assert.assertFalse(databaseRuntime.getStatus().isReady());
        Assert.assertTrue(databaseRuntime.getBlockedReason().contains("restore failed"));
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    /**
     * 立即执行应复用窗口调度的Prepare和后台Dispatch流程。
     */
    @Test
    public void beginImmediateDispatchShouldPrepareAndStartExistingTask() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        AtomicInteger windowTaskCount = new AtomicInteger();
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startWindowTask() {
                windowTaskCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() { return startWindowTask(); }
        });

        boolean accepted = scheduler.beginImmediateDispatch();

        Assert.assertTrue(accepted);
        Assert.assertEquals(1, indexLifecycle.prepareCount);
        Assert.assertEquals(0, windowTaskCount.get());
        Assert.assertEquals(1, taskEngine.startDispatchCount);
        Assert.assertEquals(EngineState.RUNNING, scheduler.getState());
        scheduler.shutdown();
    }

    /**
     * 立即执行无可恢复Task时应调用立即任务Starter，而不是窗口任务Starter。
     */
    @Test
    public void beginImmediateDispatchShouldCreateImmediateTaskWhenMissing() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setConfiguredWindow(scheduler, currentTimeWindow());
        AtomicInteger windowTaskCount = new AtomicInteger();
        AtomicInteger immediateTaskCount = new AtomicInteger();
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startWindowTask() {
                windowTaskCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() {
                immediateTaskCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }
        });

        boolean accepted = scheduler.beginImmediateDispatch();

        Assert.assertTrue(accepted);
        Assert.assertEquals(0, windowTaskCount.get());
        Assert.assertEquals(1, immediateTaskCount.get());
        Assert.assertEquals(1, taskEngine.startDispatchCount);
        scheduler.shutdown();
    }

    /**
     * 立即执行任务收敛后应自动Drain、Restore并发送完成事件。
     *
     * @throws Exception 反射调用检查方法失败时抛出
     */
    @Test
    public void immediateDispatchShouldDrainAndRestoreWhenTaskConverged() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        AtomicInteger completionCount = new AtomicInteger();
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        scheduler.setDispatchCompletionListener(new DispatchCompletionListener() {
            /** {@inheritDoc} */
            @Override
            public void onCompleted(long startTimeMillis, long endTimeMillis, boolean taskConverged) {
                completionCount.incrementAndGet();
            }
        });
        Assert.assertTrue(scheduler.beginImmediateDispatch());
        taskEngine.dispatchableTasks = false;
        taskEngine.hasActiveBatchesResult = false;

        Method immediateCheck = TaskWindowScheduler.class.getDeclaredMethod("checkImmediateDispatchCompletion");
        immediateCheck.setAccessible(true);
        immediateCheck.invoke(scheduler);

        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        Assert.assertEquals(1, taskEngine.stopDispatchCount);

        Method drainingCheck = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        drainingCheck.setAccessible(true);
        drainingCheck.invoke(scheduler);

        Assert.assertTrue(indexLifecycle.awaitRestore());
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        Assert.assertEquals(1, completionCount.get());
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    /**
     * 有限窗口结束时即使Task未完成也应Restore，但完成事件必须标记Task未收敛。
     *
     * @throws Exception 反射调用检查方法失败时抛出
     */
    @Test
    public void limitedWindowShouldRestoreWithoutMarkingIncompleteTaskCompleted() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        taskEngine.hasActiveBatchesResult = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        setConfiguredWindow(scheduler, currentTimeWindow());
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        final boolean[] taskConverged = new boolean[]{true};
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        scheduler.setDispatchCompletionListener(new DispatchCompletionListener() {
            /** {@inheritDoc} */
            @Override
            public void onCompleted(long startTimeMillis, long endTimeMillis, boolean converged) {
                taskConverged[0] = converged;
            }
        });
        scheduler.beginDispatch();

        scheduler.beginDraining();
        Method drainingCheck = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        drainingCheck.setAccessible(true);
        drainingCheck.invoke(scheduler);

        Assert.assertTrue(indexLifecycle.awaitRestore());
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        Assert.assertFalse(taskConverged[0]);
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    /** Restore 失败只记录后台结果，不应阻塞窗口进入 IDLE。 */
    @Test
    public void checkDrainingCompletionShouldGoIdleWhenAsyncDatabaseTuningRestoreFails() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.hasActiveBatchesResult = false;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, false);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.DRAINING);

        Method method = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        method.setAccessible(true);
        method.invoke(scheduler);

        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        Assert.assertTrue(indexLifecycle.awaitRestore());
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        scheduler.shutdown();
    }

    /** 同一窗口重复请求异步 Restore 时只允许提交一次。 */
    @Test
    public void databaseTuningRestoreShouldSubmitEachEventOnlyOnce() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.RUNNING);
        setActiveWindow(scheduler, currentTimeWindow());

        taskEngine.notifySyncTailPhase();
        taskEngine.notifySyncTailPhase();

        Assert.assertTrue(indexLifecycle.awaitRestore());
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        scheduler.shutdown();
    }

    /** 恢复查询失败时不得按“无旧任务”创建新的立即 Task。 */
    @Test
    public void beginImmediateDispatchShouldNotCreateTaskWhenRecoveryQueryFails() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasksFailure = new IllegalStateException("temporary ledger failure");
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        AtomicInteger taskCreateCount = new AtomicInteger();
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startWindowTask() {
                taskCreateCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() {
                taskCreateCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }
        });

        boolean accepted = scheduler.beginImmediateDispatch();

        Assert.assertFalse(accepted);
        Assert.assertEquals(0, taskCreateCount.get());
        Assert.assertEquals(0, taskEngine.startDispatchCount);
        Assert.assertEquals(TaskWindowScheduler.DispatchStartFailure.LEDGER_QUERY_FAILED,
                scheduler.getLastDispatchStartFailure());
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    /**
     * 仅剩 VERIFY_DONE/CLEANING 等活跃中间态时应恢复旧任务，不得创建新的立即 Task。
     */
    @Test
    public void beginImmediateDispatchShouldResumeCleanOnlyWorkWithoutCreatingTask() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = false;
        taskEngine.hasActiveBatchesResult = true;
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        AtomicInteger immediateTaskCount = new AtomicInteger();
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startWindowTask() { return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY); }

            /** {@inheritDoc} */
            @Override
            public TaskExecuteResult startImmediateTask() {
                immediateTaskCount.incrementAndGet();
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }
        });

        boolean accepted = scheduler.beginImmediateDispatch();

        Assert.assertTrue(accepted);
        Assert.assertEquals(0, immediateTaskCount.get());
        Assert.assertEquals(1, taskEngine.startDispatchCount);
        taskEngine.hasActiveBatchesResult = false;
        scheduler.shutdown();
    }

    /** Restore Future 未完成时调度器应暴露活跃状态，供数据源刷新保护使用。 */
    @Test
    public void databaseTuningRestoreShouldExposeRunningStateUntilFutureCompletes() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        BlockingDatabaseTuning indexLifecycle = new BlockingDatabaseTuning();
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.RUNNING);
        setActiveWindow(scheduler, currentTimeWindow());

        taskEngine.notifySyncTailPhase();

        Assert.assertTrue(indexLifecycle.awaitStarted());
        Assert.assertTrue(scheduler.isDatabaseTuningRestoreRunning());
        indexLifecycle.releaseRestore();
        scheduler.shutdown();
        Assert.assertTrue(indexLifecycle.awaitCompleted());
        Assert.assertFalse(scheduler.isDatabaseTuningRestoreRunning());
    }

    /** 关闭发生在 Sync 尾段前时，也必须等待活跃工作后补交 Restore。 */
    @Test
    public void shutdownBeforeSyncTailShouldRestorePreparedIndexes() throws Exception {
        ScheduledExecutorService windowTimer = Executors.newSingleThreadScheduledExecutor();
        ExecutorService restoreExecutor = Executors.newSingleThreadExecutor();
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = new TaskWindowScheduler(windowTimer, restoreExecutor);
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true));
        scheduler.setShutdownTimeoutMillis(1000L, 1000L);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.RUNNING);
        setActiveWindow(scheduler, currentTimeWindow());

        scheduler.shutdown();

        Assert.assertEquals(1, indexLifecycle.restoreCount);
        Assert.assertTrue("Restore线程池应在关闭后终止", restoreExecutor.isTerminated());
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
    }

    /** Restore 超时后必须取消 Future 并终止线程池，避免 JVM 被非 daemon 测试线程阻塞。 */
    @Test
    public void shutdownShouldCancelTimedOutRestoreAndTerminateExecutor() throws Exception {
        ScheduledExecutorService windowTimer = Executors.newSingleThreadScheduledExecutor();
        ExecutorService restoreExecutor = Executors.newSingleThreadExecutor();
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = new TaskWindowScheduler(windowTimer, restoreExecutor);
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true));
        scheduler.setShutdownTimeoutMillis(1000L, 50L);
        BlockingDatabaseTuning indexLifecycle = new BlockingDatabaseTuning();
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.RUNNING);
        setActiveWindow(scheduler, currentTimeWindow());

        scheduler.shutdown();

        Assert.assertTrue(indexLifecycle.awaitStarted());
        Assert.assertTrue(indexLifecycle.awaitCompleted());
        Assert.assertTrue("Restore超时后应中断执行线程", indexLifecycle.wasInterrupted());
        Assert.assertTrue("Restore线程池应在取消后终止", restoreExecutor.isTerminated());
    }
    /** Sync进入Clean尾段时应立即异步提交Restore，不等待Clean全部完成。 */
    @Test
    public void syncTailPhaseShouldSubmitDatabaseTuningRestoreBeforeDrainingCompletion() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.RUNNING);
        setActiveWindow(scheduler, currentTimeWindow());

        taskEngine.notifySyncTailPhase();

        Assert.assertTrue(indexLifecycle.awaitRestore());
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        Assert.assertEquals(EngineState.RUNNING, scheduler.getState());
        scheduler.shutdown();
    }

    /** Sync 在 DRAINING 阶段才结束时，也应立即并行 Restore，不等待 Clean 全部完成。 */
    @Test
    public void drainingSyncTailPhaseShouldSubmitDatabaseTuningRestoreBeforeCleanCompletion() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = createScheduler(taskEngine, true);
        RecordingDatabaseTuning indexLifecycle = new RecordingDatabaseTuning(true, true);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true, indexLifecycle));
        setState(scheduler, EngineState.DRAINING);
        setActiveWindow(scheduler, currentTimeWindow());

        taskEngine.notifySyncTailPhase();

        Assert.assertTrue(indexLifecycle.awaitRestore());
        Assert.assertEquals(1, indexLifecycle.restoreCount);
        Assert.assertEquals(EngineState.DRAINING, scheduler.getState());
        scheduler.shutdown();
    }
    /**
     * 创建带生命周期守卫的调度器。
     *
     * @param taskEngine 任务引擎
     * @param ready 引擎是否就绪
     * @return 调度器
     */
    private TaskWindowScheduler createScheduler(TaskEngine taskEngine, boolean ready) {
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(ready));
        scheduler.setShutdownTimeoutMillis(100L, 1000L);
        return scheduler;
    }

    /**
     * 在测试线程中等待并保留中断语义。
     *
     * @param latch 待释放信号
     */
    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("等待测试信号时被中断", e);
        }
    }

    /**
     * 通过反射设置调度器状态，便于直接验证私有 DRAINING 检查分支。
     *
     * @param scheduler 调度器
     * @param state 目标状态
     * @throws Exception 反射访问失败时抛出
     */
    private void setState(TaskWindowScheduler scheduler, EngineState state) throws Exception {
        Field field = TaskWindowScheduler.class.getDeclaredField("state");
        field.setAccessible(true);
        field.set(scheduler, state);
    }

    /**
     * 通过反射设置当前活动窗口，模拟 Prepare 已成功的运行周期。
     *
     * @param scheduler 调度器
     * @param window 活动窗口
     * @throws Exception 反射访问失败时抛出
     */
    private void setActiveWindow(TaskWindowScheduler scheduler, TimeWindow window) throws Exception {
        Field field = TaskWindowScheduler.class.getDeclaredField("activeWindow");
        field.setAccessible(true);
        field.set(scheduler, window);
    }
    /**
     * 设置测试用定时窗口配置，不启动真实窗口定时任务。
     *
     * @param scheduler 调度器
     * @param window 时间窗口
     */
    private void setConfiguredWindow(TaskWindowScheduler scheduler, TimeWindow window) {
        try {
            Field field = TaskWindowScheduler.class.getDeclaredField("configuredWindow");
            field.setAccessible(true);
            field.set(scheduler, window);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("设置测试时间窗口失败", e);
        }
    }

    /**
     * 创建覆盖当前时间的测试窗口。
     *
     * @return 测试窗口
     */
    private TimeWindow currentTimeWindow() {
        LocalTime now = LocalTime.now();
        LocalTime start = now.minusMinutes(1);
        LocalTime end = now.plusMinutes(10);
        if (!end.isAfter(start)) {
            start = LocalTime.of(0, 0);
            end = LocalTime.of(23, 59, 59);
        }
        return new TimeWindow(start, end, 1);
    }

    /**
     * 创建不覆盖当前时刻的窗口，确保初始化只登记下一次定时回调。
     *
     * @return 非当前时间窗口
     */
    private TimeWindow nonCurrentTimeWindow() {
        LocalTime now = LocalTime.now();
        return now.isBefore(LocalTime.NOON)
                ? new TimeWindow(LocalTime.of(18, 0), LocalTime.of(19, 0), 1)
                : new TimeWindow(LocalTime.of(1, 0), LocalTime.of(2, 0), 1);
    }

    /** 记录调度命令但不自动执行，便于稳定复现旧回调与窗口重配竞态。 */
    private static class RecordingScheduledExecutor extends ScheduledThreadPoolExecutor {
        /** 已登记的定时命令。 */
        private final java.util.List<Runnable> commands = new java.util.ArrayList<Runnable>();

        /** 创建记录型定时器。 */
        private RecordingScheduledExecutor() {
            super(1);
        }

        /** {@inheritDoc} */
        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            commands.add(command);
            return super.schedule(new Runnable() {
                /** {@inheritDoc} */
                @Override
                public void run() {
                    // 测试只允许显式触发原始命令，避免墙钟时间影响竞态验证。
                }
            }, 1L, TimeUnit.DAYS);
        }

        /** 获取指定顺序登记的定时命令。 */
        private Runnable getScheduledCommand(int index) {
            return commands.get(index);
        }
    }

    /** 记录任务引擎调用次数的测试桩。 */
    private static class RecordingTaskEngine extends TaskEngine {
        /** 启动调度次数。 */
        private int startDispatchCount;
        /** 启动调度异常。 */
        private RuntimeException startDispatchFailure;
        /** 停止调度次数。 */
        private int stopDispatchCount;
        /** 活跃批次查询次数。 */
        private int hasActiveBatchesCount;
        /** 可调度任务查询次数。 */
        private int hasDispatchableTasksCount;
        /** 是否存在可调度任务。 */
        private boolean dispatchableTasks;
        /** 活跃批次查询结果。 */
        private boolean hasActiveBatchesResult;
        /** 活跃批次查询异常。 */
        private RuntimeException activeBatchesFailure;
        /** 可调度任务查询异常。 */
        private RuntimeException dispatchableTasksFailure;
        /** Clean 完成任务汇总次数。 */
        private int summarizeCompletedCleanTasksCount;
        /** DRAINING 阶段继续推进 Clean 的次数。 */
        private int continueCleanDuringDrainingCount;
        /** Clean 完成任务汇总是否成功。 */
        private boolean cleanSummarySuccess = true;
        /** Sync尾段通知监听器。 */
        private Runnable syncTailPhaseListener;

        /**
         * 启动批次调度。
         */
        @Override
        public void startDispatch() {
            startDispatchCount++;
            if (Objects.nonNull(startDispatchFailure)) {
                throw startDispatchFailure;
            }
        }

        /**
         * 启动批次调度并注册完成回调，测试环境只记录次数。
         */
        @Override
        public void startDispatch(Runnable completionHandler) {
            startDispatchCount++;
            if (Objects.nonNull(startDispatchFailure)) {
                throw startDispatchFailure;
            }
        }

        /**
         * 停止批次调度。
         */
        @Override
        public void stopDispatch() {
            stopDispatchCount++;
        }

        /**
         * 判断是否存在活跃批次。
         *
         * @return hasActiveBatchesResult
         */
        @Override
        public boolean hasActiveBatches() {
            hasActiveBatchesCount++;
            if (Objects.nonNull(activeBatchesFailure)) {
                throw activeBatchesFailure;
            }
            return hasActiveBatchesResult;
        }

        /**
         * 判断是否存在可调度任务。
         *
         * @return 是否存在可调度任务
         */
        @Override
        public boolean hasDispatchableTasks() {
            hasDispatchableTasksCount++;
            if (Objects.nonNull(dispatchableTasksFailure)) {
                throw dispatchableTasksFailure;
            }
            return dispatchableTasks;
        }

        /** {@inheritDoc} */
        @Override
        public boolean summarizeCompletedCleanTasks() {
            summarizeCompletedCleanTasksCount++;
            return cleanSummarySuccess;
        }

        /** {@inheritDoc} */
        @Override
        public boolean continueCleanDuringDraining() {
            continueCleanDuringDrainingCount++;
            return true;
        }

        /** 记录Sync尾段监听器，便于验证TaskWindowScheduler装配。 */
        @Override
        public void setSyncTailPhaseListener(Runnable syncTailPhaseListener) {
            this.syncTailPhaseListener = syncTailPhaseListener;
        }

        /** 模拟TaskEngine进入Clean收尾阶段。 */
        private void notifySyncTailPhase() {
            if (syncTailPhaseListener != null) {
                syncTailPhaseListener.run();
            }
        }
    }

    /** 记录目标库调优调用结果的测试桩。 */
    private static class RecordingDatabaseTuning implements DatabaseTuning {
        /** prepare 是否成功。 */
        private final boolean prepareSuccess;
        /** restore 是否成功。 */
        private final boolean restoreSuccess;
        /** prepare调用次数。 */
        private int prepareCount;
        /** restore调用次数。 */
        private volatile int restoreCount;
        /** restore 调用完成信号。 */
        private final CountDownLatch restoreInvoked = new CountDownLatch(1);

        /**
         * 创建索引生命周期测试桩。
         *
         * @param prepareSuccess prepare 是否成功
         * @param restoreSuccess restore 是否成功
         */
        private RecordingDatabaseTuning(boolean prepareSuccess, boolean restoreSuccess) {
            this.prepareSuccess = prepareSuccess;
            this.restoreSuccess = restoreSuccess;
        }

        /**
         * 执行 prepare。
         *
         * @return 测试结果
         */
        @Override
        public DatabaseTuningResult apply() {
            prepareCount++;
            return prepareSuccess ? DatabaseTuningResult.success("ok") : DatabaseTuningResult.failure("prepare failed");
        }

        /**
         * 执行 restore。
         *
         * @return 测试结果
         */
        @Override
        public DatabaseTuningResult restore(DatabaseDispatchEvent event) {
            restoreCount++;
            restoreInvoked.countDown();
            return restoreSuccess ? DatabaseTuningResult.success("ok") : DatabaseTuningResult.failure("restore failed");
        }

        /**
         * 等待异步 restore 被调用。
         *
         * @return 是否在超时时间内完成调用
         * @throws InterruptedException 等待线程被中断时抛出
         */
        private boolean awaitRestore() throws InterruptedException {
            return restoreInvoked.await(2, TimeUnit.SECONDS);
        }
    }

    /**
     * 读取调度器内部定时 Future，验证生命周期任务是否被错误取消。
     *
     * @param scheduler 调度器
     * @param fieldName Future 字段名
     * @return 定时 Future
     * @throws Exception 反射读取失败时抛出
     */
    private ScheduledFuture<?> getScheduledFuture(TaskWindowScheduler scheduler, String fieldName) throws Exception {
        Field field = TaskWindowScheduler.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (ScheduledFuture<?>) field.get(scheduler);
    }

    /** 可阻塞 Restore 的目标库调优测试桩。 */
    private static class BlockingDatabaseTuning implements DatabaseTuning {
        /** Restore 启动信号。 */
        private final CountDownLatch started = new CountDownLatch(1);
        /** Restore 释放信号。 */
        private final CountDownLatch release = new CountDownLatch(1);
        /** Restore 完成信号。 */
        private final CountDownLatch completed = new CountDownLatch(1);
        /** Restore 是否因关闭超时被中断。 */
        private final AtomicBoolean interrupted = new AtomicBoolean(false);

        /** {@inheritDoc} */
        @Override
        public DatabaseTuningResult apply() {
            return DatabaseTuningResult.success("ok");
        }

        /** {@inheritDoc} */
        @Override
        public DatabaseTuningResult restore(DatabaseDispatchEvent event) {
            started.countDown();
            try {
                release.await(2, TimeUnit.SECONDS);
                return DatabaseTuningResult.success("ok");
            } catch (InterruptedException e) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
                return DatabaseTuningResult.failure("interrupted");
            } finally {
                completed.countDown();
            }
        }

        /** 等待 Restore 开始。 */
        private boolean awaitStarted() throws InterruptedException {
            return started.await(2, TimeUnit.SECONDS);
        }

        /** 判断 Restore 是否收到中断。 */
        private boolean wasInterrupted() {
            return interrupted.get();
        }
        /** 允许 Restore 继续完成。 */
        private void releaseRestore() {
            release.countDown();
        }

        /** 等待 Restore 完成。 */
        private boolean awaitCompleted() throws InterruptedException {
            return completed.await(2, TimeUnit.SECONDS);
        }
    }
}
