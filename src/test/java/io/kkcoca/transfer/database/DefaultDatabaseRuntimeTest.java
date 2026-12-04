package io.kkcoca.transfer.database;

import io.kkcoca.transfer.control.init.ControlTableInitializer;
import io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer;
import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionManager;
import io.kkcoca.transfer.database.connection.DatabaseEnvironmentIdentity;
import io.kkcoca.transfer.database.connection.DatabaseRole;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangeReason;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChanged;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentEventPublisher;
import io.kkcoca.transfer.database.tuning.DatabaseDispatchEvent;
import io.kkcoca.transfer.database.tuning.DatabaseTuning;
import io.kkcoca.transfer.database.tuning.DatabaseTuningCoordinator;
import io.kkcoca.transfer.database.tuning.DatabaseTuningResult;
import io.kkcoca.transfer.database.tuning.SourceDatabaseTuning;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

/** 数据库运行环境统一入口测试。 */
public class DefaultDatabaseRuntimeTest {

    @Test
    public void initializeWithoutConfigurationShouldRemainNotConfigured() {
        RecordingConnectionManager connections = new RecordingConnectionManager(false);
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), new RecordingPublisher());

        runtime.initialize(new DatabaseConfiguration(null, null));

        Assert.assertFalse(runtime.getStatus().isConfigured());
        Assert.assertFalse(runtime.getStatus().isReady());
    }

    @Test
    public void initializeWithUnavailableConnectionsShouldExposeConfiguredButNotReady() {
        RecordingConnectionManager connections = new RecordingConnectionManager(false);
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), new RecordingPublisher());

        runtime.initialize(configuration("jdbc:mysql://source", "jdbc:mysql://target"));

        Assert.assertTrue(runtime.getStatus().isConfigured());
        Assert.assertFalse(runtime.getStatus().isReady());
    }

    @Test
    public void activateShouldPrepareDatabaseAndPublishEnvironmentChange() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        RecordingPublisher publisher = new RecordingPublisher();
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), publisher);

        runtime.activate(configuration("jdbc:mysql://source", "jdbc:mysql://target"));

        Assert.assertTrue(runtime.getStatus().isReady());
        Assert.assertEquals(1, connections.activateCount);
        Assert.assertEquals(1, publisher.publishCount);
    }

    @Test
    public void activateShouldReportOnlyTheDatabaseRoleThatChanged() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        RecordingPublisher publisher = new RecordingPublisher();
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), publisher);
        runtime.activate(configuration("jdbc:mysql://source", "jdbc:mysql://target"));

        runtime.activate(configuration("jdbc:mysql://new-source", "jdbc:mysql://target"));

        Assert.assertEquals(2, publisher.publishCount);
        Assert.assertEquals(1, publisher.lastEvent.getChangedRoles().size());
        Assert.assertTrue(publisher.lastEvent.getChangedRoles().contains(DatabaseRole.SOURCE));
    }

    @Test
    public void environmentShouldMatchActivatedConnectionsBeforeEventPublication() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        EnvironmentObservingPublisher publisher = new EnvironmentObservingPublisher();
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), publisher);
        publisher.runtime = runtime;
        DatabaseConfiguration target = configuration("jdbc:mysql://source", "jdbc:mysql://target");

        runtime.activate(target);

        Assert.assertEquals(target.identity().getSource(), publisher.observedIdentity.getSource());
        Assert.assertEquals(target.identity().getTarget(), publisher.observedIdentity.getTarget());
    }

    @Test
    public void activateShouldNotSwitchConnectionsWhenPreviousTuningCannotBeRestored() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        DatabaseTuning failingTargetTuning = new FailingRestoreDatabaseTuning();
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), new RecordingPublisher(),
                new DatabaseTuningCoordinator(new SourceDatabaseTuning(), failingTargetTuning));
        runtime.initialize(configuration("jdbc:mysql://old-source", "jdbc:mysql://old-target"));

        try {
            runtime.activate(configuration("jdbc:mysql://new-source", "jdbc:mysql://new-target"));
            Assert.fail("旧环境调优恢复失败时必须阻止连接切换");
        } catch (IllegalStateException expected) {
            Assert.assertTrue(expected.getMessage().contains("数据库环境切换前恢复调优失败"));
        }
        Assert.assertEquals(0, connections.activateCount);
    }

    @Test
    public void activateShouldRestorePreviousEnvironmentWhenPreparationFails() throws Exception {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        RecordingPublisher publisher = new RecordingPublisher();
        TargetDatabaseInitializer bootstrapService = preparedBootstrap();
        Mockito.doThrow(new IllegalStateException("prepare failed")).when(bootstrapService).initialize();
        DefaultDatabaseRuntime runtime = runtime(connections, bootstrapService, publisher);
        DatabaseConfiguration previous = configuration("jdbc:mysql://old-source", "jdbc:mysql://old-target");
        runtime.initialize(previous);

        try {
            runtime.activate(configuration("jdbc:mysql://new-source", "jdbc:mysql://new-target"));
            Assert.fail("准备失败必须向调用方报告");
        } catch (IllegalStateException expected) {
            Assert.assertTrue(expected.getMessage().contains("数据库环境激活失败"));
        }

        Assert.assertEquals(2, connections.activateCount);
        Assert.assertEquals(2, publisher.events.size());
        Assert.assertEquals(DatabaseEnvironmentChangeReason.ACTIVATED, publisher.events.get(0).getReason());
        Assert.assertEquals(DatabaseEnvironmentChangeReason.RESTORED, publisher.events.get(1).getReason());
        Assert.assertEquals(previous.identity().getSource(), runtime.captureEnvironment().getIdentity().getSource());
        Assert.assertEquals(previous.identity().getTarget(), runtime.captureEnvironment().getIdentity().getTarget());
    }

    @Test
    public void beforeDispatchShouldBlockRuntimeWhenTuningCompensationFails() {
        DatabaseTuning sourceTuning = Mockito.mock(DatabaseTuning.class);
        DatabaseTuning targetTuning = Mockito.mock(DatabaseTuning.class);
        Mockito.when(sourceTuning.apply()).thenReturn(DatabaseTuningResult.success("source applied"));
        Mockito.when(sourceTuning.restore(DatabaseDispatchEvent.TASK_START_FAILED))
                .thenReturn(DatabaseTuningResult.failure("source restore failed"));
        Mockito.when(targetTuning.apply()).thenReturn(DatabaseTuningResult.failure("target apply failed"));
        DefaultDatabaseRuntime runtime = runtime(new RecordingConnectionManager(true), preparedBootstrap(),
                new RecordingPublisher(), new DatabaseTuningCoordinator(sourceTuning, targetTuning));
        runtime.activate(configuration("jdbc:mysql://source", "jdbc:mysql://target"));

        DatabaseTuningResult result = runtime.beforeDispatch();

        Assert.assertTrue(result.isBlockingFailure());
        Assert.assertFalse(runtime.getStatus().isReady());
        Assert.assertTrue(runtime.getStatus().getMessage().contains("source restore failed"));
    }

    @Test
    public void activateShouldRestorePreviousEnvironmentWhenSwitchListenerFails() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        FailFirstPublisher publisher = new FailFirstPublisher();
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), publisher);
        DatabaseConfiguration previous = configuration("jdbc:mysql://old-source", "jdbc:mysql://old-target");
        runtime.initialize(previous);

        try {
            runtime.activate(configuration("jdbc:mysql://new-source", "jdbc:mysql://new-target"));
            Assert.fail("同步监听失败必须回滚数据库环境");
        } catch (IllegalStateException expected) {
            Assert.assertTrue(expected.getMessage().contains("数据库环境激活失败"));
        }

        Assert.assertEquals(2, connections.activateCount);
        Assert.assertEquals(previous.identity().getSource(), runtime.captureEnvironment().getIdentity().getSource());
        Assert.assertEquals(previous.identity().getTarget(), runtime.captureEnvironment().getIdentity().getTarget());
    }

    /** 同一连接完成目标库升级后仍必须通知 Writer 失效元数据缓存。 */
    @Test
    public void upgradeTargetShouldInvalidateArchiveRoleWhenIdentityIsUnchanged() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        RecordingPublisher publisher = new RecordingPublisher();
        TargetDatabaseInitializer initializer = preparedBootstrap();
        DefaultDatabaseRuntime runtime = runtime(connections, initializer, publisher);
        DatabaseConfiguration configuration = configuration("jdbc:mysql://source", "jdbc:mysql://target");
        runtime.initialize(configuration);

        runtime.upgradeTarget(configuration);

        try {
            Mockito.verify(initializer).upgrade();
        } catch (Exception e) {
            throw new AssertionError("验证目标库升级委派失败", e);
        }
        Assert.assertTrue(runtime.getStatus().isReady());
        Assert.assertEquals(DatabaseEnvironmentChangeReason.TARGET_UPGRADED,
                publisher.lastEvent.getReason());
        Assert.assertEquals(1, publisher.lastEvent.getChangedRoles().size());
        Assert.assertTrue(publisher.lastEvent.getChangedRoles().contains(DatabaseRole.TARGET));
    }

    /** 升级连接切换监听失败时必须恢复请求前数据库环境。 */
    @Test
    public void upgradeTargetShouldRestorePreviousEnvironmentWhenSwitchListenerFails() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        FailFirstPublisher publisher = new FailFirstPublisher();
        DefaultDatabaseRuntime runtime = runtime(connections, preparedBootstrap(), publisher);
        DatabaseConfiguration previous = configuration("jdbc:mysql://old-source", "jdbc:mysql://old-target");
        runtime.initialize(previous);

        try {
            runtime.upgradeTarget(configuration("jdbc:mysql://new-source", "jdbc:mysql://new-target"));
            Assert.fail("同步监听失败必须回滚数据库环境");
        } catch (IllegalStateException expected) {
            Assert.assertTrue(expected.getMessage().contains("目标库升级失败"));
        }

        Assert.assertEquals(2, connections.activateCount);
        Assert.assertEquals(previous.identity().getSource(), runtime.captureEnvironment().getIdentity().getSource());
        Assert.assertEquals(previous.identity().getTarget(), runtime.captureEnvironment().getIdentity().getTarget());
    }

    /** 启动检查异常无消息时应提供稳定诊断，不得把空消息暴露为运行状态。 */
    @Test
    public void initializeShouldUseStableMessageWhenFailureHasNoMessage() {
        RecordingConnectionManager connections = new RecordingConnectionManager(true);
        ControlTableInitializer initializer = Mockito.mock(ControlTableInitializer.class);
        Mockito.doThrow(new IllegalStateException()).when(initializer).initializeSourceControlTables();
        DefaultDatabaseRuntime runtime = new DefaultDatabaseRuntime(connections, initializer,
                preparedBootstrap(), noOpTuningCoordinator(), new RecordingPublisher());

        runtime.initialize(configuration("jdbc:mysql://source", "jdbc:mysql://target"));

        Assert.assertFalse(runtime.getStatus().isReady());
        Assert.assertTrue(runtime.getStatus().getMessage().contains("数据库启动检查失败"));
        Assert.assertTrue(runtime.getStatus().getMessage().contains("IllegalStateException"));
    }

    private DefaultDatabaseRuntime runtime(RecordingConnectionManager connections,
            TargetDatabaseInitializer bootstrapService, DatabaseEnvironmentEventPublisher publisher) {
        return runtime(connections, bootstrapService, publisher, noOpTuningCoordinator());
    }

    /** @return 源库、目标库均不做物理调优的协调器 */
    private DatabaseTuningCoordinator noOpTuningCoordinator() {
        SourceDatabaseTuning noOpTuning = new SourceDatabaseTuning();
        return new DatabaseTuningCoordinator(noOpTuning, noOpTuning);
    }

    private DefaultDatabaseRuntime runtime(RecordingConnectionManager connections,
            TargetDatabaseInitializer bootstrapService, DatabaseEnvironmentEventPublisher publisher,
            DatabaseTuningCoordinator tuningCoordinator) {
        ControlTableInitializer initializer = Mockito.mock(ControlTableInitializer.class);
        return new DefaultDatabaseRuntime(connections, initializer, bootstrapService, tuningCoordinator, publisher);
    }

    private TargetDatabaseInitializer preparedBootstrap() {
        TargetDatabaseInitializer bootstrapService = Mockito.mock(TargetDatabaseInitializer.class);
        DatabaseVersionStatus version = new DatabaseVersionStatus(
                true, "901", "901", false, "版本一致");
        Mockito.when(bootstrapService.checkVersion()).thenReturn(version);
        return bootstrapService;
    }

    private DatabaseConfiguration configuration(String sourceUrl, String archiveUrl) {
        DatabaseConnectionConfiguration source = connection(sourceUrl, "source");
        DatabaseConnectionConfiguration target = connection(archiveUrl, "target");
        return new DatabaseConfiguration(source, target);
    }

    private DatabaseConnectionConfiguration connection(String jdbcUrl, String username) {
        return new DatabaseConnectionConfiguration(username, null, null, jdbcUrl,
                null, null, null);
    }

    private static final class RecordingConnectionManager implements DatabaseConnectionManager {
        private final boolean available;
        private int activateCount;

        private RecordingConnectionManager(boolean available) {
            this.available = available;
        }

        @Override
        public void activate(DatabaseConfiguration configuration) {
            activateCount++;
        }

        @Override
        public void clear() {
        }

        @Override
        public boolean isAvailable() {
            return available;
        }
    }

    private static final class RecordingPublisher implements DatabaseEnvironmentEventPublisher {
        private int publishCount;
        private DatabaseEnvironmentChanged lastEvent;
        private final List<DatabaseEnvironmentChanged> events = new ArrayList<DatabaseEnvironmentChanged>();

        @Override
        public void publish(DatabaseEnvironmentChanged event) {
            publishCount++;
            lastEvent = event;
            events.add(event);
        }
    }

    private static final class FailingRestoreDatabaseTuning implements DatabaseTuning {

        @Override
        public DatabaseTuningResult apply() {
            return DatabaseTuningResult.success("applied");
        }

        @Override
        public DatabaseTuningResult restore(DatabaseDispatchEvent event) {
            return DatabaseTuningResult.failure("restore failed");
        }
    }

    private static final class EnvironmentObservingPublisher implements DatabaseEnvironmentEventPublisher {
        private DefaultDatabaseRuntime runtime;
        private DatabaseEnvironmentIdentity observedIdentity;

        @Override
        public void publish(DatabaseEnvironmentChanged event) {
            observedIdentity = runtime.captureEnvironment().getIdentity();
        }
    }

    private static final class FailFirstPublisher implements DatabaseEnvironmentEventPublisher {
        private int publishCount;

        @Override
        public void publish(DatabaseEnvironmentChanged event) {
            publishCount++;
            if (publishCount == 1) {
                throw new IllegalStateException("listener failed");
            }
        }
    }
}
