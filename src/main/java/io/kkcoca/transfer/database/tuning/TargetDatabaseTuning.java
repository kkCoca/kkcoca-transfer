package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.control.enums.IndexControlStatus;
import io.kkcoca.transfer.control.exception.ControlException;
import io.kkcoca.transfer.database.bootstrap.supplement.execute.LiquibaseSchemaDifferenceApplier;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.CollectionUtils;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 通过索引控制账本管理一次Dispatch期间的目标库临时索引调优。 */
public class TargetDatabaseTuning implements DatabaseTuning {

    private static final Logger LOGGER = LoggerFactory.getLogger(TargetDatabaseTuning.class);

    private final IndexControlDao indexControlDao;
    private final DataSource targetDataSource;
    private final JdbcTemplate targetJdbcTemplate;
    private final DatabaseResolver databaseResolver;
    private final SchemaNormalizer schemaNormalizer;
    private final LiquibaseSchemaDifferenceApplier schemaDifferenceApplier;
    private final List<TransferObjectDefinition<?>> transferObjectDefinitions;

    /** 创建目标库索引调优实现。 */
    public TargetDatabaseTuning(IndexControlDao indexControlDao, DataSource targetDataSource,
            JdbcTemplate targetJdbcTemplate, DatabaseResolver databaseResolver,
            SchemaNormalizer schemaNormalizer,
            List<? extends TransferObjectDefinition<?>> transferObjectDefinitions) {
        this(indexControlDao, targetDataSource, targetJdbcTemplate, databaseResolver,
                schemaNormalizer, new LiquibaseSchemaDifferenceApplier(), transferObjectDefinitions);
    }

    /** 创建可替换DDL生成器的目标库索引调优实现，供同包测试验证方言行为。 */
    TargetDatabaseTuning(IndexControlDao indexControlDao, DataSource targetDataSource,
            JdbcTemplate targetJdbcTemplate, DatabaseResolver databaseResolver,
            SchemaNormalizer schemaNormalizer, LiquibaseSchemaDifferenceApplier schemaDifferenceApplier,
            List<? extends TransferObjectDefinition<?>> transferObjectDefinitions) {
        this.indexControlDao = Objects.requireNonNull(indexControlDao, "索引控制账本DAO不能为空");
        this.targetDataSource = Objects.requireNonNull(targetDataSource, "目标库数据源不能为空");
        this.targetJdbcTemplate = Objects.requireNonNull(targetJdbcTemplate, "目标库JdbcTemplate不能为空");
        this.databaseResolver = Objects.requireNonNull(databaseResolver, "数据库类型解析器不能为空");
        this.schemaNormalizer = Objects.requireNonNull(schemaNormalizer, "结构归一化器不能为空");
        this.schemaDifferenceApplier = Objects.requireNonNull(
                schemaDifferenceApplier, "结构差异应用器不能为空");
        this.transferObjectDefinitions = Collections.unmodifiableList(
                new ArrayList<TransferObjectDefinition<?>>(Objects.requireNonNull(
                        transferObjectDefinitions, "转储对象定义不能为空")));
    }

    /** Dispatch启动前恢复历史遗留记录并删除本轮可治理普通索引。 */
    @Override
    public synchronized DatabaseTuningResult apply() {
        List<String> tableNames = resolveTransferTableNames();
        List<IndexControl> pendingControls = indexControlDao.findPendingRestoreControls();
        if (CollectionUtils.isEmpty(tableNames) && CollectionUtils.isEmpty(pendingControls)) {
            return DatabaseTuningResult.success("未启用目标库索引调优");
        }
        DatabaseDialect dialect = resolveDialect();
        DatabaseTuningResult recoverResult = recoverDanglingControls(dialect, pendingControls);
        if (!recoverResult.isSuccess()) {
            return recoverResult;
        }
        List<IndexControl.IndexDefinition> indexes;
        try {
            indexes = readControllableIndexes(tableNames, dialect);
        } catch (Exception e) {
            LOGGER.error("读取目标库索引控制定义失败", e);
            return DatabaseTuningResult.failure(e.getMessage());
        }
        if (CollectionUtils.isEmpty(indexes)) {
            return DatabaseTuningResult.success("目标库无可控制普通索引");
        }
        IndexControl control = indexControlDao.createControl(indexes);
        return dropControlIndexes(control, dialect);
    }

    /** 按Dispatch生命周期事件恢复目标库临时索引调优。 */
    @Override
    public synchronized DatabaseTuningResult restore(DatabaseDispatchEvent event) {
        Objects.requireNonNull(event, "数据库调度事件不能为空");
        if (event == DatabaseDispatchEvent.SHUTDOWN_UNSAFE) {
            return DatabaseTuningResult.success("活跃工作未收敛，跳过目标库DDL恢复");
        }
        List<IndexControl> pendingControls = indexControlDao.findPendingRestoreControls();
        if (CollectionUtils.isEmpty(pendingControls)) {
            return DatabaseTuningResult.success("无待恢复目标库索引控制记录");
        }
        return restorePendingControls(resolveDialect(), pendingControls);
    }

    /** 基于目标库连接解析数据库方言。 */
    protected DatabaseDialect resolveDialect() {
        return DatabaseDialects.get(databaseResolver.resolve(targetDataSource));
    }

    /** 解析显式启用索引治理的目标库业务表。 */
    protected List<String> resolveTransferTableNames() {
        if (CollectionUtils.isEmpty(transferObjectDefinitions)) {
            return Collections.emptyList();
        }
        Set<String> tableNames = new LinkedHashSet<String>();
        for (TransferObjectDefinition<?> definition : transferObjectDefinitions) {
            if (Objects.nonNull(definition) && Objects.nonNull(definition.getTableName())
                    && definition.isIndexLifecycleManaged()) {
                tableNames.add(definition.getTableName());
            }
        }
        return new ArrayList<String>(tableNames);
    }

    private DatabaseTuningResult recoverDanglingControls(DatabaseDialect dialect,
            List<IndexControl> controls) {
        for (IndexControl control : controls) {
            DatabaseTuningResult result = restoreControl(control, dialect);
            if (!result.isSuccess()) {
                return DatabaseTuningResult.failure(
                        "历史目标库索引控制记录恢复失败，阻断本轮转储: " + result.getMessage());
            }
        }
        return DatabaseTuningResult.success("历史目标库索引控制记录恢复完成");
    }

    private DatabaseTuningResult restorePendingControls(DatabaseDialect dialect,
            List<IndexControl> controls) {
        DatabaseTuningResult lastResult = DatabaseTuningResult.success("目标库索引恢复完成");
        for (IndexControl control : controls) {
            lastResult = restoreControl(control, dialect);
            if (!lastResult.isSuccess()) {
                return lastResult;
            }
        }
        return lastResult;
    }

    private DatabaseTuningResult dropControlIndexes(IndexControl control, DatabaseDialect dialect) {
        List<IndexControl.IndexDefinition> droppedIndexes = new ArrayList<IndexControl.IndexDefinition>();
        int droppedCount = 0;
        try {
            for (IndexControl.IndexDefinition index : control.getIndexes()) {
                dropIndex(dialect, index);
                droppedIndexes.add(index);
                droppedCount++;
                indexControlDao.updateState(control.getId(), IndexControlStatus.PREPARED,
                        droppedCount, 0, null);
                control.setDroppedCount(droppedCount);
            }
            indexControlDao.updateState(control.getId(), IndexControlStatus.DROPPED,
                    droppedCount, 0, null);
            return DatabaseTuningResult.success("目标库普通索引删除完成");
        } catch (Exception e) {
            LOGGER.error("删除目标库索引失败，开始恢复已删除索引", e);
            DatabaseTuningResult restoreResult = restoreDroppedIndexes(
                    control, dialect, droppedIndexes, droppedCount, e.getMessage());
            return restoreResult.isSuccess() ? DatabaseTuningResult.failure(e.getMessage()) : restoreResult;
        }
    }

    private DatabaseTuningResult restoreDroppedIndexes(IndexControl control, DatabaseDialect dialect,
            List<IndexControl.IndexDefinition> droppedIndexes, int droppedCount, String failReason) {
        int restoredCount = 0;
        try {
            for (IndexControl.IndexDefinition index : droppedIndexes) {
                restoreIndex(dialect, index);
                restoredCount++;
            }
            indexControlDao.updateState(control.getId(), IndexControlStatus.FAILED,
                    droppedCount, restoredCount, failReason);
            return DatabaseTuningResult.success("目标库索引删除失败，已恢复删除成功的索引");
        } catch (Exception restoreException) {
            LOGGER.error("删除失败后的目标库索引恢复失败", restoreException);
            indexControlDao.updateState(control.getId(), IndexControlStatus.RESTORE_FAILED,
                    droppedCount, restoredCount, restoreException.getMessage());
            return DatabaseTuningResult.failure(restoreException.getMessage());
        }
    }

    private DatabaseTuningResult restoreControl(IndexControl control, DatabaseDialect dialect) {
        int restoredCount = 0;
        try {
            for (IndexControl.IndexDefinition index : control.getIndexes()) {
                restoreIndex(dialect, index);
                restoredCount++;
            }
            indexControlDao.updateState(control.getId(), IndexControlStatus.RESTORED,
                    control.getDroppedCount(), restoredCount, null);
            return DatabaseTuningResult.success("目标库索引恢复完成");
        } catch (Exception e) {
            LOGGER.error("恢复目标库索引失败", e);
            indexControlDao.updateState(control.getId(), IndexControlStatus.RESTORE_FAILED,
                    control.getDroppedCount(), restoredCount, e.getMessage());
            return DatabaseTuningResult.failure(e.getMessage());
        }
    }

    /** 读取目标表上可安全删除和恢复的普通索引。 */
    List<IndexControl.IndexDefinition> readControllableIndexes(
            List<String> tableNames, DatabaseDialect dialect) {
        if (CollectionUtils.isEmpty(tableNames)) {
            return new ArrayList<IndexControl.IndexDefinition>();
        }
        try {
            LogicalSchema schema = schemaNormalizer.normalize(
                    targetDataSource, tableNames, dialect.getType());
            List<IndexControl.IndexDefinition> indexes = new ArrayList<IndexControl.IndexDefinition>();
            for (String tableName : tableNames) {
                LogicalTable table = schema.getTable(tableName);
                if (Objects.isNull(table)) {
                    continue;
                }
                for (LogicalIndex index : table.getIndexes().values()) {
                    if (isControllableIndex(dialect, index)) {
                        indexes.add(new IndexControl.IndexDefinition(table.getName(), index.getName(),
                                index.isUnique(), index.getColumns()));
                    }
                }
            }
            return indexes;
        } catch (Exception e) {
            throw new ControlException("读取数据源索引 metadata 失败", e);
        }
    }

    boolean dropIndex(DatabaseDialect dialect, IndexControl.IndexDefinition index) {
        if (!indexExists(dialect, index.getTableName(), index.getIndexName())) {
            return true;
        }
        executeGeneratedDdl(schemaDifferenceApplier.generateDropIndexDdl(targetDataSource,
                dialect.getType(), index.getTableName(), index.getIndexName()));
        return true;
    }

    boolean restoreIndex(DatabaseDialect dialect, IndexControl.IndexDefinition index) {
        if (indexExists(dialect, index.getTableName(), index.getIndexName())) {
            return true;
        }
        LogicalIndex logicalIndex = new LogicalIndex(
                index.getIndexName(), index.isUnique(), index.getColumns(), false);
        try {
            executeGeneratedDdl(schemaDifferenceApplier.generateCreateIndexDdl(targetDataSource,
                    dialect.getType(), index.getTableName(), logicalIndex));
        } catch (RuntimeException e) {
            if (dialect.getType() != DatabaseType.GBASE || !isGbaseEquivalentIndexAlreadyExists(e)) {
                throw e;
            }
            LOGGER.info("GBase目标列组已有等价索引，按恢复成功处理：{}.{}",
                    index.getTableName(), index.getIndexName());
        }
        return true;
    }

    boolean indexExists(DatabaseDialect dialect, String tableName, String indexName) {
        try {
            Number count = targetJdbcTemplate.queryForObject(
                    dialect.indexExistsSql(tableName, indexName), Number.class);
            return Objects.nonNull(count) && count.intValue() > 0;
        } catch (Exception e) {
            throw new ControlException("检查索引是否存在失败: " + tableName + "." + indexName, e);
        }
    }

    private boolean isGbaseEquivalentIndexAlreadyExists(Throwable failure) {
        Throwable current = failure;
        while (Objects.nonNull(current)) {
            if (current instanceof SQLException && ((SQLException) current).getErrorCode() == -350) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean isControllableIndex(DatabaseDialect dialect, LogicalIndex index) {
        return Objects.nonNull(index)
                && !index.isPrimaryKey()
                && !index.isForeignKeySupporting()
                && dialect.supportsIndexControl(index.isUnique(), index.getColumns());
    }

    private void executeGeneratedDdl(List<String> ddls) {
        if (CollectionUtils.isEmpty(ddls)) {
            return;
        }
        for (String ddl : ddls) {
            targetJdbcTemplate.execute(ddl);
        }
    }
}
