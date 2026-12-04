package io.kkcoca.transfer.task;

import io.kkcoca.transfer.WindowTaskStarter;
import io.kkcoca.transfer.EngineState;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import io.kkcoca.transfer.window.TimeWindow;
import io.kkcoca.transfer.test.StubDatabaseRuntime;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalTime;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.Mockito.*;

/** 空范围 Task 的真实调度准入、同步恢复及后续窗口契约。 */
public class EmptyTaskDispatchTest {
    private final TaskEngine engine = mock(TaskEngine.class);
    private final TaskWindowScheduler scheduler = new TaskWindowScheduler();
    private final StubDatabaseRuntime database = spy(new StubDatabaseRuntime(true));
    private final AtomicReference<TaskExecuteResult> result = new AtomicReference<>(
            TaskExecuteResult.success(1L, null, 0, 0, 0, TaskStatus.DONE));

    public EmptyTaskDispatchTest() {
        scheduler.setTaskEngine(engine);
        scheduler.setDatabaseRuntime(database);
        when(engine.awaitDispatchStopped(anyLong(), any())).thenReturn(true);
        when(engine.continueCleanDuringDraining()).thenReturn(true);
        when(engine.summarizeCompletedCleanTasks()).thenReturn(true);
        scheduler.setWindowTaskStarter(new WindowTaskStarter() {
            public TaskExecuteResult startWindowTask() { return result.get(); }
            public TaskExecuteResult startImmediateTask() { return result.get(); }
        });
    }

    @After public void close() { scheduler.shutdown(); }

    @Test
    public void repeatedEmptyRequestsShouldRestoreAndStayIdle() {
        Assert.assertTrue(scheduler.beginImmediateDispatch());
        Assert.assertTrue(scheduler.beginImmediateDispatch());
        Assert.assertTrue(scheduler.isLastDispatchEmpty());
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        verify(database, times(2)).handleDispatchEvent(DatabaseDispatchEvent.CLEAN_DONE);
        verify(database, never()).handleDispatchEvent(DatabaseDispatchEvent.TASK_START_FAILED);
        verify(engine, never()).startDispatch();

        result.set(null);
        Assert.assertFalse(scheduler.beginImmediateDispatch());
        Assert.assertFalse(scheduler.isLastDispatchEmpty());
        Assert.assertEquals(TaskWindowScheduler.DispatchStartFailure.TASK_CREATION_FAILED,
                scheduler.getLastDispatchStartFailure());
    }

    @Test
    public void restoreFailureMustNotBecomeEmptySuccess() {
        doReturn(DatabaseTuningResult.failure("restore failed")).when(database)
                .handleDispatchEvent(DatabaseDispatchEvent.CLEAN_DONE);
        Assert.assertFalse(scheduler.beginImmediateDispatch());
        Assert.assertFalse(scheduler.isLastDispatchEmpty());
        Assert.assertFalse(database.getStatus().isReady());
        Assert.assertEquals(TaskWindowScheduler.DispatchStartFailure.DATABASE_TUNING_RESTORE_COMPENSATION_FAILED,
                scheduler.getLastDispatchStartFailure());
        verify(engine, never()).startDispatch();
    }

    @Test
    public void emptyScheduledTaskShouldKeepNextWindowAndNotStayRunning() {
        scheduler.initWindow(new TimeWindow(LocalTime.of(0, 0), LocalTime.of(23, 59), 1));
        scheduler.beginDispatch();
        Assert.assertTrue(scheduler.isLastDispatchEmpty());
        Assert.assertEquals(EngineState.IDLE, scheduler.getState());
        ScheduledFuture<?> next = (ScheduledFuture<?>) ReflectionTestUtils.getField(scheduler, "nextWindowScheduledFuture");
        Assert.assertNotNull(next);
        Assert.assertFalse(next.isCancelled());
        verify(database).handleDispatchEvent(DatabaseDispatchEvent.CLEAN_DONE);
        verify(engine, never()).startDispatch();
    }

    @Test
    public void recoveryAfterEmptyTaskMustNotReuseEmptyOutcome() {
        Assert.assertTrue(scheduler.beginImmediateDispatch());
        when(engine.hasWindowRecoveryWork()).thenReturn(true);
        result.set(TaskExecuteResult.failure(null, null, "must not create another task"));
        Assert.assertTrue(scheduler.beginImmediateDispatch());
        Assert.assertFalse(scheduler.isLastDispatchEmpty());
        verify(engine).startDispatch(any(Runnable.class));
    }
}
