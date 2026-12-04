package io.kkcoca.transfer.task;

import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.service.ControlService;
import org.junit.Assert;
import org.junit.Test;

import java.sql.Timestamp;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * TaskWindowScheduler 关闭阶段 Scheduled Clean 收敛测试。
 *
 * @author by AI.Coding
 * @date 2026-08-26
 */
public class TaskWindowSchedulerShutdownTest {

    /** 仅有未运行 READY Task 时关闭阶段不得反复执行 Clean 对账。 */
    @Test(timeout = 2000L)
    public void shouldFinishQuicklyWhenOnlyReadyTaskExists() {
        ControlService controlService = mock(ControlService.class);
        TaskControl readyTask = new TaskControl();
        readyTask.setId(100L);
        readyTask.setStatus(TaskStatus.READY.name());
        when(controlService.listExecutableTasks(any(Timestamp.class), anyInt(), anyInt()))
                .thenReturn(Collections.singletonList(readyTask));
        when(controlService.listCleanableTaskIds(anyInt(), anyInt())).thenReturn(Collections.emptyList());
        when(controlService.hasActiveBatches()).thenReturn(false);
        when(controlService.hasRunningSyncBatches()).thenReturn(false);
        TaskEngine taskEngine = new TaskEngine();
        taskEngine.setControlService(controlService);
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);

        long startNanos = System.nanoTime();
        scheduler.shutdown();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        taskEngine.shutdown();

        Assert.assertTrue("仅有READY任务时关闭应立即收敛，elapsedMillis=" + elapsedMillis,
                elapsedMillis < 1000L);
        verify(controlService, never()).listExecutableTasks(any(Timestamp.class), anyInt(), anyInt());
    }
}
