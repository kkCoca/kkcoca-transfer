package io.kkcoca.transfer.database.tuning;


import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.control.enums.IndexControlStatus;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.test.TestTransferRecord;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.mockito.Mockito.mock;

/**
 * 验证目标库索引调优账本、补偿和表范围解析。
 *
 * @author by AI.Coding
 * @date 2026-07-08
 */
public class TargetDatabaseTuningLifecycleTest {

    /** 测试控制账本 DAO。 */
    private RecordingIndexControlDao indexControlDao;
    /** 目标库调优实现。 */
    private RecordingTargetDatabaseTuning service;

    /**
     * 初始化测试桩。
     */
    @Before
    public void setUp() {
        indexControlDao = new RecordingIndexControlDao();
        service = new RecordingTargetDatabaseTuning(indexControlDao);
    }

    /**
     * prepare 成功时应创建控制记录、删除索引并标记 DROPPED。
     */
    @Test
    public void prepareShouldCreateControlDropAndMarkDropped() {
        service.indexes = Arrays.asList(index("IDX_A"));

        DatabaseTuningResult result = service.apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(1, service.dropCount);
        Assert.assertEquals(IndexControlStatus.DROPPED, indexControlDao.lastState);
        Assert.assertEquals(1, indexControlDao.lastDroppedCount);
    }

    /**
     * prepare 删除过程中应逐项记录 PREPARED 进度，避免宕机后账本丢失已删除数量。
     */
    @Test
    public void prepareShouldPersistPreparedDropProgress() {
        service.indexes = Arrays.asList(index("IDX_A"), index("IDX_B"));

        DatabaseTuningResult result = service.apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals(IndexControlStatus.PREPARED, indexControlDao.states.get(0));
        Assert.assertEquals(1, indexControlDao.droppedCounts.get(0).intValue());
        Assert.assertEquals(IndexControlStatus.PREPARED, indexControlDao.states.get(1));
        Assert.assertEquals(2, indexControlDao.droppedCounts.get(1).intValue());
        Assert.assertEquals(IndexControlStatus.DROPPED, indexControlDao.lastState);
    }

    /**
     * 删除失败时应恢复已删除索引并标记 FAILED。
     */
    @Test
    public void prepareShouldRestoreDroppedIndexesWhenDropFails() {
        service.indexes = Arrays.asList(index("IDX_A"), index("IDX_B"));
        service.failDropIndexName = "IDX_B";

        DatabaseTuningResult result = service.apply();

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(2, service.dropCount);
        Assert.assertEquals(1, service.restoreCount);
        Assert.assertEquals(IndexControlStatus.FAILED, indexControlDao.lastState);
        Assert.assertEquals(1, indexControlDao.lastDroppedCount);
        Assert.assertEquals(1, indexControlDao.lastRestoredCount);
    }

    /**
     * 删除失败后的补偿恢复如果部分失败，应保留已恢复数量。
     */
    @Test
    public void prepareShouldKeepRestoredCountWhenCompensationRestorePartiallyFails() {
        service.indexes = Arrays.asList(index("IDX_A"), index("IDX_B"), index("IDX_C"));
        service.failDropIndexName = "IDX_C";
        service.failRestoreIndexName = "IDX_B";

        DatabaseTuningResult result = service.apply();

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(IndexControlStatus.RESTORE_FAILED, indexControlDao.lastState);
        Assert.assertEquals(2, indexControlDao.lastDroppedCount);
        Assert.assertEquals(1, indexControlDao.lastRestoredCount);
    }

    /**
     * 历史控制记录恢复失败时应阻断新窗口 prepare。
     */
    @Test
    public void recoverFailureShouldBlockPrepare() {
        IndexControl pending = control(Arrays.asList(index("IDX_A")));
        indexControlDao.pending = Arrays.asList(pending);
        service.failRestoreIndexName = "IDX_A";

        DatabaseTuningResult result = service.apply();

        Assert.assertFalse(result.isSuccess());
        Assert.assertEquals(0, service.dropCount);
        Assert.assertEquals(IndexControlStatus.RESTORE_FAILED, indexControlDao.lastState);
    }

    /**
     * 解析业务表时只应返回显式参与索引生命周期治理的同步定义。
     */
    @Test
    public void resolveTransferTableNamesShouldOnlyReturnManagedDefinitions() {
        ExposedTargetDatabaseTuning exposedService = new ExposedTargetDatabaseTuning(Arrays.asList(
                TransferObjectDefinition.of("ColSummary", "COL_SUMMARY", TestTransferRecord.class),
                TransferObjectDefinition.of("CtpAffair", "CTP_AFFAIR", TestTransferRecord.class).withIndexLifecycleManaged(),
                null,
                TransferObjectDefinition.of("WfWorkitemHistory", "WF_WORKITEM_HISTORY", TestTransferRecord.class)
                        .withIndexLifecycleManaged(),
                TransferObjectDefinition.of("CtpAffairCopy", "CTP_AFFAIR", TestTransferRecord.class).withIndexLifecycleManaged()));

        Assert.assertEquals(Arrays.asList("CTP_AFFAIR", "WF_WORKITEM_HISTORY"), exposedService.resolveManagedTableNames());
    }

    /**
     * 创建索引定义。
     *
     * @param indexName 索引名
     * @return 索引定义
     */
    private IndexControl.IndexDefinition index(String indexName) {
        return new IndexControl.IndexDefinition("CTP_AFFAIR", indexName, false, Arrays.asList("MEMBER_ID"));
    }

    /**
     * 创建控制记录。
     *
     * @param indexes 索引定义
     * @return 控制记录
     */
    private IndexControl control(List<IndexControl.IndexDefinition> indexes) {
        IndexControl control = new IndexControl();
        control.setId(1L);
        control.setStatus(IndexControlStatus.DROPPED);
        control.setDroppedCount(indexes.size());
        control.setIndexes(indexes);
        return control;
    }

    /** 暴露目标表解析结果的调优测试桩。 */
    private static class ExposedTargetDatabaseTuning extends TargetDatabaseTuning {

        private ExposedTargetDatabaseTuning(List<? extends TransferObjectDefinition<?>> definitions) {
            super(mock(IndexControlDao.class), mock(DataSource.class), mock(JdbcTemplate.class),
                    mock(io.kkcoca.transfer.database.dialect.DatabaseResolver.class),
                    mock(io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer.class),
                    definitions);
        }
        /**
         * 解析参与索引生命周期治理的表名。
         *
         * @return 受控表名列表
         */
        private List<String> resolveManagedTableNames() {
            return super.resolveTransferTableNames();
        }
    }

    /** 测试控制账本 DAO。 */
    private static class RecordingIndexControlDao extends IndexControlDao {
        /** 待恢复控制记录。 */
        private List<IndexControl> pending = new ArrayList<IndexControl>();
        /** 最近更新状态。 */
        private IndexControlStatus lastState;
        /** 最近删除数量。 */
        private int lastDroppedCount;
        /** 最近恢复数量。 */
        private int lastRestoredCount;
        /** 状态更新历史。 */
        private final List<IndexControlStatus> states = new ArrayList<IndexControlStatus>();
        /** 删除数量更新历史。 */
        private final List<Integer> droppedCounts = new ArrayList<Integer>();

        /**
         * 创建控制记录。
         *
         * @param indexes 索引定义
         * @return 控制记录
         */
        @Override
        public IndexControl createControl(List<IndexControl.IndexDefinition> indexes) {
            IndexControl control = new IndexControl();
            control.setId(1L);
            control.setStatus(IndexControlStatus.PREPARED);
            control.setIndexes(indexes);
            control.setIndexCount(indexes.size());
            return control;
        }

        /**
         * 更新状态。
         *
         * @param controlId 控制记录 ID
         * @param state 生命周期状态
         * @param droppedCount 删除成功数量
         * @param restoredCount 恢复成功数量
         * @param failReason 失败原因
         */
        @Override
        public void updateState(Long controlId, IndexControlStatus state, int droppedCount, int restoredCount, String failReason) {
            this.lastState = state;
            this.lastDroppedCount = droppedCount;
            this.lastRestoredCount = restoredCount;
            this.states.add(state);
            this.droppedCounts.add(droppedCount);
        }

        /**
         * 查询待恢复控制记录。
         *
         * @return 待恢复控制记录
         */
        @Override
        public List<IndexControl> findPendingRestoreControls() {
            return pending;
        }
    }

    /** 记录目标库索引调优调用结果的测试桩。 */
    private static class RecordingTargetDatabaseTuning extends TargetDatabaseTuning {
        /** 读取结果。 */
        private List<IndexControl.IndexDefinition> indexes = Collections.emptyList();
        /** 删除次数。 */
        private int dropCount;
        /** 恢复次数。 */
        private int restoreCount;
        /** 需要模拟删除失败的索引名。 */
        private String failDropIndexName;
        /** 需要模拟恢复失败的索引名。 */
        private String failRestoreIndexName;
        /** 测试方言。 */
        private final DatabaseDialect dialect = DatabaseDialects.get(DatabaseType.MYSQL);

        private RecordingTargetDatabaseTuning(IndexControlDao indexControlDao) {
            super(indexControlDao, mock(DataSource.class), mock(JdbcTemplate.class),
                    mock(io.kkcoca.transfer.database.dialect.DatabaseResolver.class),
                    mock(io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer.class),
                    Collections.<TransferObjectDefinition<?>>emptyList());
        }

        /**
         * 固定返回测试方言。
         *
         * @return 测试方言
         */
        @Override
        protected DatabaseDialect resolveDialect() {
            return dialect;
        }

        /**
         * 固定返回测试业务表。
         *
         * @return 测试业务表
         */
        @Override
        protected List<String> resolveTransferTableNames() {
            return Arrays.asList("CTP_AFFAIR");
        }

        /**
         * 读取索引。
         *
         * @param tableNames 业务表名列表
         * @param dialect 数据库方言
         * @return 索引定义
         */
        @Override
        List<IndexControl.IndexDefinition> readControllableIndexes(List<String> tableNames, DatabaseDialect dialect) {
            return indexes;
        }

        /**
         * 删除索引。
         *
         * @param dialect 数据库方言
         * @param index 索引定义
         * @return true
         */
        @Override
        boolean dropIndex(DatabaseDialect dialect, IndexControl.IndexDefinition index) {
            dropCount++;
            if (index.getIndexName().equals(failDropIndexName)) {
                throw new RuntimeException("drop failed");
            }
            return true;
        }

        /**
         * 恢复索引。
         *
         * @param dialect 数据库方言
         * @param index 索引定义
         * @return true
         */
        @Override
        boolean restoreIndex(DatabaseDialect dialect, IndexControl.IndexDefinition index) {
            restoreCount++;
            if (index.getIndexName().equals(failRestoreIndexName)) {
                throw new RuntimeException("restore failed");
            }
            return true;
        }
    }
}
