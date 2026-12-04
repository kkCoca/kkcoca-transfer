package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.database.connection.DatabaseRole;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 源库和目标库调优时机协调测试。 */
public class DatabaseTuningCoordinatorTest {

    @Test
    public void beforeDispatchShouldApplySourceThenTarget() {
        List<String> calls = new ArrayList<String>();
        RecordingDatabaseTuning source = successfulTuning(DatabaseRole.SOURCE, calls);
        RecordingDatabaseTuning target = successfulTuning(DatabaseRole.TARGET, calls);

        DatabaseTuningResult result = new DatabaseTuningCoordinator(source, target).beforeDispatch();

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(Arrays.asList("SOURCE.apply", "TARGET.apply"), calls);
    }

    @Test
    public void beforeDispatchShouldRestoreSourceWhenTargetApplyFails() {
        List<String> calls = new ArrayList<String>();
        RecordingDatabaseTuning source = successfulTuning(DatabaseRole.SOURCE, calls);
        RecordingDatabaseTuning target = successfulTuning(DatabaseRole.TARGET, calls);
        target.applyResult = DatabaseTuningResult.failure("target apply failed");

        DatabaseTuningResult result = new DatabaseTuningCoordinator(source, target).beforeDispatch();

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals("target apply failed", result.getMessage());
        Assert.assertEquals(Arrays.asList("SOURCE.apply", "TARGET.apply",
                "SOURCE.restore.TASK_START_FAILED"), calls);
    }

    @Test
    public void beforeDispatchShouldReturnBlockingFailureWhenSourceCompensationFails() {
        List<String> calls = new ArrayList<String>();
        RecordingDatabaseTuning source = successfulTuning(DatabaseRole.SOURCE, calls);
        RecordingDatabaseTuning target = successfulTuning(DatabaseRole.TARGET, calls);
        target.applyResult = DatabaseTuningResult.failure("target apply failed");
        source.restoreResult = DatabaseTuningResult.failure("source restore failed");

        DatabaseTuningResult result = new DatabaseTuningCoordinator(source, target).beforeDispatch();

        Assert.assertFalse(result.isSuccess());
        Assert.assertTrue(result.isBlockingFailure());
        Assert.assertTrue(result.getMessage().contains("target apply failed"));
        Assert.assertTrue(result.getMessage().contains("source restore failed"));
    }

    @Test
    public void syncDoneShouldRestoreOnlyTarget() {
        List<String> calls = new ArrayList<String>();
        DatabaseTuningCoordinator coordinator = new DatabaseTuningCoordinator(
                successfulTuning(DatabaseRole.SOURCE, calls),
                successfulTuning(DatabaseRole.TARGET, calls));

        DatabaseTuningResult result = coordinator.handle(DatabaseDispatchEvent.SYNC_DONE);

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(Arrays.asList("TARGET.restore.SYNC_DONE"), calls);
    }

    @Test
    public void cleanDoneShouldRestoreSourceThenTarget() {
        List<String> calls = new ArrayList<String>();
        DatabaseTuningCoordinator coordinator = new DatabaseTuningCoordinator(
                successfulTuning(DatabaseRole.SOURCE, calls),
                successfulTuning(DatabaseRole.TARGET, calls));

        DatabaseTuningResult result = coordinator.handle(DatabaseDispatchEvent.CLEAN_DONE);

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(Arrays.asList("SOURCE.restore.CLEAN_DONE", "TARGET.restore.CLEAN_DONE"), calls);
    }

    @Test
    public void environmentSwitchShouldRestoreTargetBeforeSource() {
        List<String> calls = new ArrayList<String>();
        DatabaseTuningCoordinator coordinator = new DatabaseTuningCoordinator(
                successfulTuning(DatabaseRole.SOURCE, calls),
                successfulTuning(DatabaseRole.TARGET, calls));

        DatabaseTuningResult result = coordinator.handle(DatabaseDispatchEvent.ENVIRONMENT_SWITCH);

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(Arrays.asList("TARGET.restore.ENVIRONMENT_SWITCH",
                "SOURCE.restore.ENVIRONMENT_SWITCH"), calls);
    }

    private RecordingDatabaseTuning successfulTuning(DatabaseRole role, List<String> calls) {
        return new RecordingDatabaseTuning(role, calls);
    }

    private static final class RecordingDatabaseTuning implements DatabaseTuning {
        private final DatabaseRole role;
        private final List<String> calls;
        private DatabaseTuningResult applyResult = DatabaseTuningResult.success("applied");
        private DatabaseTuningResult restoreResult = DatabaseTuningResult.success("restored");

        private RecordingDatabaseTuning(DatabaseRole role, List<String> calls) {
            this.role = role;
            this.calls = calls;
        }

        @Override
        public DatabaseTuningResult apply() {
            calls.add(role + ".apply");
            return applyResult;
        }

        @Override
        public DatabaseTuningResult restore(DatabaseDispatchEvent event) {
            calls.add(role + ".restore." + event);
            return restoreResult;
        }
    }
}
