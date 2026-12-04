package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.List;

import static org.mockito.Mockito.mock;

/** 目标库索引调优生命周期测试。 */
public class TargetDatabaseTuningTest {

    @Test
    public void applyShouldSkipDialectWhenIndexTuningIsUnused() {
        RecordingTargetDatabaseTuning tuning = tuning(new EmptyIndexControlDao());

        DatabaseTuningResult result = tuning.apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(0, tuning.resolveDialectCount);
    }

    @Test
    public void restoreShouldSkipDialectWhenNoControlNeedsRecovery() {
        RecordingTargetDatabaseTuning tuning = tuning(new EmptyIndexControlDao());

        DatabaseTuningResult result = tuning.restore(DatabaseDispatchEvent.SYNC_DONE);

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(0, tuning.resolveDialectCount);
    }

    @Test
    public void applyShouldRecoverPendingControlsBeforePreparingCurrentDispatch() {
        RecordingTargetDatabaseTuning tuning = tuning(new PendingIndexControlDao());
        tuning.failOnDialectResolution = false;

        DatabaseTuningResult result = tuning.apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(1, tuning.resolveDialectCount);
    }

    @Test
    public void unsafeShutdownShouldNeverResolveDialectOrRestoreIndexes() {
        RecordingTargetDatabaseTuning tuning = tuning(new PendingIndexControlDao());

        DatabaseTuningResult result = tuning.restore(DatabaseDispatchEvent.SHUTDOWN_UNSAFE);

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(0, tuning.resolveDialectCount);
    }

    private RecordingTargetDatabaseTuning tuning(IndexControlDao indexControlDao) {
        return new RecordingTargetDatabaseTuning(indexControlDao);
    }

    private static class EmptyIndexControlDao extends IndexControlDao {
        @Override
        public List<IndexControl> findPendingRestoreControls() {
            return Collections.emptyList();
        }
    }

    private static class PendingIndexControlDao extends EmptyIndexControlDao {
        @Override
        public List<IndexControl> findPendingRestoreControls() {
            IndexControl control = new IndexControl();
            control.setId(1L);
            control.setDroppedCount(0);
            control.setIndexes(Collections.<IndexControl.IndexDefinition>emptyList());
            return Collections.singletonList(control);
        }

        @Override
        public void updateState(Long controlId,
                io.kkcoca.transfer.control.enums.IndexControlStatus status,
                int droppedCount, int restoredCount, String failReason) {
            // 只验证生命周期编排会执行恢复分支。
        }
    }

    private static class RecordingTargetDatabaseTuning extends TargetDatabaseTuning {
        private int resolveDialectCount;
        private boolean failOnDialectResolution = true;

        RecordingTargetDatabaseTuning(IndexControlDao indexControlDao) {
            super(indexControlDao, mock(DataSource.class), mock(JdbcTemplate.class),
                    mock(DatabaseResolver.class), mock(SchemaNormalizer.class),
                    Collections.emptyList());
        }

        @Override
        protected DatabaseDialect resolveDialect() {
            resolveDialectCount++;
            if (failOnDialectResolution) {
                throw new AssertionError("无索引调优动作时不应解析目标库方言");
            }
            return DatabaseDialects.get(DatabaseType.MYSQL);
        }
    }
}
