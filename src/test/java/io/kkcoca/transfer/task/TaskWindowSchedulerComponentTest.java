package io.kkcoca.transfer.task;

import io.kkcoca.transfer.WindowTaskStarter;
import io.kkcoca.transfer.EngineState;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import io.kkcoca.transfer.test.StubDatabaseRuntime;
import org.junit.Assert;
import org.junit.Test;

import java.lang.reflect.Method;

/**
 * 统一调度集成测试，验证 IDLE→RUNNING→DRAINING→IDLE 完整生命周期。
 *
 * @author by AI.Coding
 * @date 2026-06-25
 */
public class TaskWindowSchedulerComponentTest {

    @Test
    public void fullWindowLifecycleIdleRunningDrainingIdle() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        taskEngine.hasActiveBatchesResult = false;
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true));
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            @Override
            public TaskExecuteResult startWindowTask() {
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            @Override
            public TaskExecuteResult startImmediateTask() {
                return startWindowTask();
            }
        });

        Assert.assertTrue("立即执行应成功进入后台调度", scheduler.beginImmediateDispatch());
        Assert.assertEquals("应立即进入RUNNING", EngineState.RUNNING, scheduler.getState());
        Assert.assertTrue("调度应已启动", taskEngine.startDispatchCount > 0);

        scheduler.stopNow();
        Assert.assertEquals("停止请求应先进入DRAINING", EngineState.DRAINING, scheduler.getState());
        completeDraining(scheduler);
        Assert.assertEquals("后台收尾完成后应回到IDLE", EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    @Test
    public void engineNotReadyShouldNotStartDispatch() {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(false));

        Assert.assertFalse("引擎未就绪时立即执行应被拒绝", scheduler.beginImmediateDispatch());
        Assert.assertEquals("引擎未就绪不应进入RUNNING", EngineState.IDLE, scheduler.getState());
        Assert.assertEquals("调度不应启动", 0, taskEngine.startDispatchCount);
        scheduler.shutdown();
    }

    @Test
    public void drainingNoActiveBatchesShouldGoIdle() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.hasActiveBatchesResult = false;
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true));
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            @Override
            public TaskExecuteResult startWindowTask() {
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            @Override
            public TaskExecuteResult startImmediateTask() {
                return startWindowTask();
            }
        });

        Assert.assertTrue("立即执行应成功进入后台调度", scheduler.beginImmediateDispatch());
        Assert.assertEquals(EngineState.RUNNING, scheduler.getState());

        scheduler.stopNow();
        Assert.assertEquals("stop后应先进入DRAINING", EngineState.DRAINING, scheduler.getState());
        completeDraining(scheduler);
        Assert.assertEquals("无活跃批次时后台收尾应进入IDLE",
                EngineState.IDLE, scheduler.getState());
        scheduler.shutdown();
    }

    @Test
    public void manualStopShouldRemainSetAfterDrainingCompletion() throws Exception {
        RecordingTaskEngine taskEngine = new RecordingTaskEngine();
        taskEngine.dispatchableTasks = true;
        taskEngine.hasActiveBatchesResult = false;
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(new StubDatabaseRuntime(true));
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            @Override
            public TaskExecuteResult startWindowTask() {
                return TaskExecuteResult.success(1L, null, 1, 0, 0, TaskStatus.READY);
            }

            @Override
            public TaskExecuteResult startImmediateTask() {
                return startWindowTask();
            }
        });

        Assert.assertTrue("立即执行应成功进入后台调度", scheduler.beginImmediateDispatch());
        Assert.assertEquals(EngineState.RUNNING, scheduler.getState());
        scheduler.stopNow();
        Assert.assertTrue("stopNow后manualStop应为true", scheduler.isManualStop());
        Assert.assertEquals("stop后应先进入DRAINING", EngineState.DRAINING, scheduler.getState());
        completeDraining(scheduler);
        Assert.assertEquals("后台收尾完成后应回到IDLE", EngineState.IDLE, scheduler.getState());
        Assert.assertTrue("下一个窗口实际触发前manualStop应保持true", scheduler.isManualStop());
        scheduler.shutdown();
    }

    /**
     * 直接触发后台 DRAINING 完成检查，避免集成测试等待真实五秒定时器。
     *
     * @param scheduler 时间窗口调度器
     * @throws Exception 反射调用失败时抛出
     */
    private void completeDraining(TaskWindowScheduler scheduler) throws Exception {
        Method method = TaskWindowScheduler.class.getDeclaredMethod("checkDrainingCompletion");
        method.setAccessible(true);
        method.invoke(scheduler);
    }

    private static class RecordingTaskEngine extends TaskEngine {
        int startDispatchCount;
        int stopDispatchCount;
        boolean dispatchableTasks = true;
        boolean hasActiveBatchesResult;

        @Override
        public void startDispatch() {
            startDispatchCount++;
        }

        @Override
        public void startDispatch(Runnable completionHandler) {
            startDispatchCount++;
        }

        @Override
        public void stopDispatch() {
            stopDispatchCount++;
        }

        @Override
        public boolean hasActiveBatches() {
            return hasActiveBatchesResult;
        }

        @Override
        public boolean hasDispatchableTasks() {
            return dispatchableTasks;
        }

        @Override
        public boolean continueCleanDuringDraining() {
            return true;
        }

        @Override
        public boolean summarizeCompletedCleanTasks() {
            return true;
        }
    }

}
