package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.database.DatabaseRuntime;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 单次调度数据库调优生命周期测试。 */
public class DatabaseDispatchLifecycleTest {

    @Test
    public void beforeDispatchShouldDelegateToDatabaseRuntime() {
        DatabaseRuntime runtime = Mockito.mock(DatabaseRuntime.class);
        Mockito.when(runtime.beforeDispatch()).thenReturn(DatabaseTuningResult.success("prepared"));
        DatabaseDispatchLifecycle lifecycle = lifecycle(runtime);

        Assert.assertTrue(lifecycle.beforeDispatch());

        Mockito.verify(runtime).beforeDispatch();
        lifecycle.shutdown();
    }

    @Test
    public void restoreEventsShouldBeSubmittedOnlyOncePerDispatch() {
        DatabaseRuntime runtime = Mockito.mock(DatabaseRuntime.class);
        Mockito.when(runtime.beforeDispatch()).thenReturn(DatabaseTuningResult.success("prepared"));
        Mockito.when(runtime.handleDispatchEvent(Mockito.any(DatabaseDispatchEvent.class)))
                .thenReturn(DatabaseTuningResult.success("restored"));
        DatabaseDispatchLifecycle lifecycle = lifecycle(runtime);
        Assert.assertTrue(lifecycle.beforeDispatch());

        lifecycle.onSyncDone();
        lifecycle.onSyncDone();
        lifecycle.onCleanDone();
        lifecycle.onCleanDone();

        Mockito.verify(runtime).handleDispatchEvent(DatabaseDispatchEvent.SYNC_DONE);
        Mockito.verify(runtime).handleDispatchEvent(DatabaseDispatchEvent.CLEAN_DONE);
        lifecycle.shutdown();
    }

    @Test
    public void taskStartFailureShouldRestoreSynchronously() {
        DatabaseRuntime runtime = Mockito.mock(DatabaseRuntime.class);
        Mockito.when(runtime.handleDispatchEvent(DatabaseDispatchEvent.TASK_START_FAILED))
                .thenReturn(DatabaseTuningResult.success("restored"));
        DatabaseDispatchLifecycle lifecycle = lifecycle(runtime);

        Assert.assertTrue(lifecycle.restoreAfterTaskStartFailure());

        Mockito.verify(runtime).handleDispatchEvent(DatabaseDispatchEvent.TASK_START_FAILED);
        lifecycle.shutdown();
    }

    @Test
    public void failedAsyncRestoreShouldBlockNextDispatchPreparation() {
        DatabaseRuntime runtime = Mockito.mock(DatabaseRuntime.class);
        Mockito.when(runtime.beforeDispatch()).thenReturn(DatabaseTuningResult.success("prepared"));
        Mockito.when(runtime.handleDispatchEvent(DatabaseDispatchEvent.CLEAN_DONE))
                .thenReturn(DatabaseTuningResult.failure("restore failed"));
        DatabaseDispatchLifecycle lifecycle = lifecycle(runtime);
        Assert.assertTrue(lifecycle.beforeDispatch());

        lifecycle.onCleanDone();

        Assert.assertFalse(lifecycle.beforeDispatch());
        Mockito.verify(runtime, Mockito.times(1)).beforeDispatch();
        lifecycle.shutdown();
    }

    @Test
    public void unsafeShutdownShouldNotWaitForRunningRestore() throws Exception {
        final Object runtimeMonitor = new Object();
        final CountDownLatch restoreStarted = new CountDownLatch(1);
        final CountDownLatch releaseRestore = new CountDownLatch(1);
        DatabaseRuntime runtime = Mockito.mock(DatabaseRuntime.class);
        Mockito.when(runtime.handleDispatchEvent(Mockito.any(DatabaseDispatchEvent.class)))
                .thenAnswer(invocation -> {
                    synchronized (runtimeMonitor) {
                        DatabaseDispatchEvent event = invocation.getArgument(0);
                        if (event == DatabaseDispatchEvent.SYNC_DONE) {
                            restoreStarted.countDown();
                            releaseRestore.await();
                        }
                        return DatabaseTuningResult.success("restored");
                    }
                });
        DatabaseDispatchLifecycle lifecycle = new DatabaseDispatchLifecycle(
                Executors.newSingleThreadExecutor());
        lifecycle.setDatabaseRuntime(runtime);
        lifecycle.onSyncDone();
        Assert.assertTrue(restoreStarted.await(1L, TimeUnit.SECONDS));
        ExecutorService shutdownCaller = Executors.newSingleThreadExecutor();
        Future<?> unsafeShutdown = shutdownCaller.submit(new Runnable() {
            @Override
            public void run() {
                lifecycle.onUnsafeShutdown();
            }
        });

        try {
            unsafeShutdown.get(200L, TimeUnit.MILLISECONDS);
        } finally {
            releaseRestore.countDown();
            shutdownCaller.shutdownNow();
            lifecycle.shutdown();
        }
    }

    @Test
    public void shutdownShouldRejectNewSyncRestoreBeforeUnsafeNotification() {
        DatabaseRuntime runtime = Mockito.mock(DatabaseRuntime.class);
        Mockito.when(runtime.handleDispatchEvent(Mockito.any(DatabaseDispatchEvent.class)))
                .thenReturn(DatabaseTuningResult.success("restored"));
        DatabaseDispatchLifecycle lifecycle = lifecycle(runtime);

        lifecycle.beginShutdown();
        lifecycle.onSyncDone();
        lifecycle.onUnsafeShutdown();

        Mockito.verify(runtime, Mockito.never()).handleDispatchEvent(DatabaseDispatchEvent.SYNC_DONE);
        Mockito.verify(runtime).handleDispatchEvent(DatabaseDispatchEvent.SHUTDOWN_UNSAFE);
        lifecycle.shutdown();
    }

    private DatabaseDispatchLifecycle lifecycle(DatabaseRuntime runtime) {
        DatabaseDispatchLifecycle lifecycle = new DatabaseDispatchLifecycle(new DirectExecutorService());
        lifecycle.setDatabaseRuntime(runtime);
        return lifecycle;
    }

    private static final class DirectExecutorService extends AbstractExecutorService {
        private boolean shutdown;

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return shutdown;
        }

        @Override
        public void execute(Runnable command) {
            command.run();
        }
    }
}
