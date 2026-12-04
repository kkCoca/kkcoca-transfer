package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.TransferEngine;
import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.TransferRequest;
import io.kkcoca.transfer.control.entity.BatchControl;
import io.kkcoca.transfer.control.entity.ItemControl;
import io.kkcoca.transfer.control.entity.TaskControl;
import io.kkcoca.transfer.control.enums.BatchStatus;
import io.kkcoca.transfer.control.enums.FailStage;
import io.kkcoca.transfer.control.enums.ItemCleanStatus;
import io.kkcoca.transfer.control.enums.TaskStatus;
import io.kkcoca.transfer.control.init.ControlTableInitializer;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.database.DatabaseRuntime;
import io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer;
import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.definition.TransferObjectRelation;
import io.kkcoca.transfer.definition.TransferRecord;
import io.kkcoca.transfer.stage.sync.SyncReader;
import io.kkcoca.transfer.stage.sync.SyncWriter;
import io.kkcoca.transfer.task.BatchExecutor;
import io.kkcoca.transfer.task.TaskEngine;
import io.kkcoca.transfer.dto.TaskExecuteResult;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.Test;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证用户只提供双数据源时即可获得完整的框架默认装配。 */
public class KKCocaTransferAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KKCocaTransferAutoConfiguration.class))
            .withUserConfiguration(TestDataSources.class);

    /** 验证双数据源默认装配创建新批次领取服务 Bean，且不保留旧 Bean 名。 */
    @Test
    public void shouldCreateTransferEngineFromTwoNamedDataSources() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(TaskEngine.class);
            assertThat(context).doesNotHaveBean("produceStage");
            assertThat(context).doesNotHaveBean("producerService");
            assertThat(context).doesNotHaveBean("batchClaimService");
            assertThat(context).doesNotHaveBean("batchQueue");
            assertThat(context).hasSingleBean(BatchExecutor.class);
            assertThat(context).hasSingleBean(ControlService.class);
            assertThat(context).hasSingleBean(SyncReader.class);
            assertThat(context).hasBean("syncWriter");
            assertThat(context.getBean(SyncWriter.class))
                    .isSameAs(context.getBean("syncWriter"));
            assertThat(context).hasSingleBean(DatabaseRuntime.class);
            assertThat(context).hasSingleBean(TargetDatabaseInitializer.class);
            assertThat(context).hasBean("targetDatabaseInitializer");
            assertThat(context).doesNotHaveBean("targetDatabaseLifecycle");
        });
    }

    /** Batch 每轮领取量必须受实际执行线程容量约束，防止领取后排队超时。 */
    @Test
    public void shouldLimitBatchClaimsToBatchExecutorConcurrency() {
        contextRunner.withPropertyValues(
                "datatransfer.engine.sync-threads=2",
                "datatransfer.engine.max-claim-count=8")
                .run(context -> {
                    Object service = ReflectionTestUtils.getField(context.getBean(TaskEngine.class),
                            "batchClaimService");
                    assertThat(ReflectionTestUtils.getField(service, "maxClaimCount"))
                            .isEqualTo(Integer.valueOf(2));
                });
    }

    @Test
    public void shouldSubmitAndCompleteTaskThroughPublicTransferEngine() {
        contextRunner.withUserConfiguration(OrderTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.root-batch-size=10")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    source.execute("create table if not exists TEST_ORDER (ID integer primary key)");
                    source.update("insert or replace into TEST_ORDER (ID) values (?)", 101L);

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("order-target");
                    request.parameter("minId", 101L);

                    TransferEngine engine = context.getBean(TransferEngine.class);
                    TaskExecuteResult result = engine.createTask(request);

                    assertThat(result.hasFailure()).isFalse();
                    assertThat(result.getTotalBatchCount()).isEqualTo(1);
                    assertThat(engine.isDispatchRunning()).isFalse();
                    assertThat(engine.hasActiveBatches()).isFalse();
                });
    }
    @Test
    public void shouldExposeOnlyOneSyncWriterBean() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(SyncWriter.class);
            assertThat(context).doesNotHaveBean("duplicateKeyAsSuccessSyncWriter");
        });
    }

    @Test
    public void shouldCreateTaskAndBatchesFromTransferInstanceInSpringBootContext() {
        contextRunner.withUserConfiguration(OrderTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.root-batch-size=2")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    source.execute("create table TEST_ORDER (ID integer primary key)");
                    source.update("insert into TEST_ORDER (ID) values (?)", 1L);
                    source.update("insert into TEST_ORDER (ID) values (?)", 2L);
                    source.update("insert into TEST_ORDER (ID) values (?)", 3L);
                    source.update("insert into TEST_ORDER (ID) values (?)", 4L);

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("order-target");
                    request.setTaskName("订单归档");
                    request.parameter("minId", 2L);

                    TaskExecuteResult result = context.getBean(TaskEngine.class).createTask(request);

                    assertThat(result.hasFailure()).isFalse();
                    assertThat(result.getTotalBatchCount()).isEqualTo(2);
                    ControlService controlService = context.getBean(ControlService.class);
                    TaskControl task = controlService.getTask(result.getTaskId());
                    assertThat(task.getTaskName()).isEqualTo("订单归档");
                    assertThat(task.getModule()).isEqualTo("order-target");
                    assertThat(task.getRootTable()).isEqualTo("TEST_ORDER");
                    assertThat(task.getRootObjectType()).isEqualTo("Order");

                    List<BatchControl> batches = controlService.listBatches(result.getTaskId());
                    assertThat(batches).hasSize(2);
                    RootIdsCodec codec = new RootIdsCodec();
                    assertThat(codec.decode(batches.get(0).getRootIds())).containsExactly(2L, 3L);
                    assertThat(codec.decode(batches.get(1).getRootIds())).containsExactly(4L);
                });
    }

    @Test
    public void shouldRunNeutralTransferFromReadyToDoneThroughPublicTaskEngine() {
        contextRunner.withUserConfiguration(OrderTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.root-batch-size=10")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    JdbcTemplate target = context.getBean("targetJdbcTemplate", JdbcTemplate.class);
                    source.execute("create table if not exists TEST_ORDER (ID integer primary key)");
                    target.execute("create table if not exists TEST_ORDER (ID integer primary key)");
                    source.update("delete from TEST_ORDER");
                    target.update("delete from TEST_ORDER");
                    source.update("insert into TEST_ORDER (ID) values (?)", 1L);
                    source.update("insert into TEST_ORDER (ID) values (?)", 2L);
                    source.update("insert into TEST_ORDER (ID) values (?)", 3L);

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("order-target");
                    request.parameter("minId", 1L);

                    TaskExecuteResult result = context.getBean(TaskEngine.class).runTask(request);

                    assertThat(result.hasFailure()).isFalse();
                    assertThat(result.getTaskStatus()).isEqualTo(TaskStatus.DONE);
                    assertThat(result.getSuccessBatchCount()).isEqualTo(1);
                    assertThat(target.queryForList("select ID from TEST_ORDER order by ID", Long.class))
                            .containsExactly(1L, 2L, 3L);
                    ControlService controlService = context.getBean(ControlService.class);
                    assertThat(controlService.listBatches(result.getTaskId()))
                            .allMatch(batch -> BatchStatus.DONE.name().equals(batch.getStatus()));
                });
    }

    @Test
    public void shouldPreserveFullRowAndCompleteInlineCleanWithRealSqliteTransactions() {
        contextRunner.withUserConfiguration(CleanOrderTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.root-batch-size=10")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    JdbcTemplate target = context.getBean("targetJdbcTemplate", JdbcTemplate.class);
                    source.execute("create table if not exists TEST_ORDER "
                            + "(ID integer primary key, NOTE text, EMPTY_VALUE text)");
                    target.execute("create table if not exists TEST_ORDER "
                            + "(ID integer primary key, NOTE text, EMPTY_VALUE text)");
                    source.update("delete from TEST_ORDER");
                    target.update("delete from TEST_ORDER");
                    String dirtyText = "中文-'quote'-\"double\"-\\backslash\nsecond line";
                    source.update("insert into TEST_ORDER (ID, NOTE, EMPTY_VALUE) values (?,?,?)",
                            7L, dirtyText, "");

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("order-target");
                    request.parameter("minId", 7L);
                    TaskExecuteResult result = context.getBean(TaskEngine.class).runTask(request);

                    assertThat(result.hasFailure()).isFalse();
                    assertThat(result.getTaskStatus()).isEqualTo(TaskStatus.DONE);
                    assertThat(source.queryForObject(
                            "select count(*) from TEST_ORDER where ID=7", Integer.class)).isZero();
                    assertThat(target.queryForObject(
                            "select NOTE from TEST_ORDER where ID=7", String.class)).isEqualTo(dirtyText);
                    assertThat(target.queryForObject(
                            "select EMPTY_VALUE from TEST_ORDER where ID=7", String.class)).isEmpty();
                    ControlService controlService = context.getBean(ControlService.class);
                    List<ItemControl> items = controlService.listItems(
                            controlService.listBatches(result.getTaskId()).get(0).getId());
                    assertThat(items).hasSize(1);
                    assertThat(items.get(0).getCleanStatus())
                            .isEqualTo(ItemCleanStatus.CLEANED.name());
                    assertThat(items.get(0).getReadCount()).isEqualTo(1);
                    assertThat(items.get(0).getWriteCount()).isEqualTo(1);
                    assertThat(items.get(0).getCleanCount()).isEqualTo(1);
                });
    }

    @Test
    public void shouldExecuteRealRecursiveRelationAndStopAtVisitedRoot() {
        contextRunner.withUserConfiguration(RecursiveTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.max-retry-count=0")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    JdbcTemplate target = context.getBean("targetJdbcTemplate", JdbcTemplate.class);
                    createRecursiveTables(source);
                    createRecursiveTables(target);
                    source.update("insert into ROOT_OBJECT (ID,PROCESS_ID) values (?,?)", 1L, "p1");
                    source.update("insert into ROOT_OBJECT (ID,PROCESS_ID) values (?,?)", 2L, "p2");
                    source.update("insert into SUBPROCESS_OBJECT (ID,MAIN_PROCESS_ID,PROCESS_ID) values (?,?,?)",
                            11L, "p1", "p2");
                    source.update("insert into SUBPROCESS_OBJECT (ID,MAIN_PROCESS_ID,PROCESS_ID) values (?,?,?)",
                            12L, "p2", "p1");

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("recursive-target");
                    TaskExecuteResult result = context.getBean(TaskEngine.class).runTask(request);

                    assertThat(result.getTaskStatus()).isEqualTo(TaskStatus.DONE);
                    assertThat(target.queryForList(
                            "select ID from ROOT_OBJECT order by ID", Long.class)).containsExactly(1L, 2L);
                    assertThat(target.queryForList(
                            "select ID from SUBPROCESS_OBJECT order by ID", Long.class)).containsExactly(11L, 12L);
                    ControlService controlService = context.getBean(ControlService.class);
                    Long batchId = controlService.listBatches(result.getTaskId()).get(0).getId();
                    assertThat(controlService.listItems(batchId)).extracting(ItemControl::getObjectType)
                            .containsExactly("Root", "Subprocess", "Root", "Subprocess");
                });
    }

    @Test
    public void shouldRollbackRootAndItemsWhenChildTargetTableIsMissing() {
        contextRunner.withUserConfiguration(RecursiveTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.max-retry-count=0")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    JdbcTemplate target = context.getBean("targetJdbcTemplate", JdbcTemplate.class);
                    createRecursiveTables(source);
                    target.execute("create table ROOT_OBJECT (ID integer primary key, PROCESS_ID text)");
                    source.update("insert into ROOT_OBJECT (ID,PROCESS_ID) values (?,?)", 1L, "p1");
                    source.update("insert into SUBPROCESS_OBJECT (ID,MAIN_PROCESS_ID,PROCESS_ID) values (?,?,?)",
                            11L, "p1", "p2");

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("recursive-target");
                    TaskExecuteResult result = context.getBean(TaskEngine.class).runTask(request);

                    assertThat(result.getTaskStatus()).isEqualTo(TaskStatus.FAILED);
                    assertThat(target.queryForObject(
                            "select count(*) from ROOT_OBJECT", Integer.class)).isZero();
                    ControlService controlService = context.getBean(ControlService.class);
                    BatchControl batch = controlService.listBatches(result.getTaskId()).get(0);
                    assertThat(batch.getStatus()).isEqualTo(BatchStatus.FAILED.name());
                    assertThat(batch.getFailStage()).isEqualTo(FailStage.SYNC.name());
                    assertThat(controlService.listItems(batch.getId())).isEmpty();
                });
    }

    @Test
    public void shouldRollbackArchiveWriteWhenItemLedgerInsertFails() {
        contextRunner.withUserConfiguration(OrderTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.max-retry-count=0")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    JdbcTemplate target = context.getBean("targetJdbcTemplate", JdbcTemplate.class);
                    source.execute("create table TEST_ORDER (ID integer primary key)");
                    target.execute("create table TEST_ORDER (ID integer primary key)");
                    source.update("insert into TEST_ORDER (ID) values (?)", 1L);
                    source.execute("drop table DT_TRANSFER_ITEM");

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("order-target");
                    request.parameter("minId", 1L);
                    TaskExecuteResult result = context.getBean(TaskEngine.class).runTask(request);

                    assertThat(result.getTaskStatus()).isEqualTo(TaskStatus.FAILED);
                    assertThat(target.queryForObject(
                            "select count(*) from TEST_ORDER", Integer.class)).isZero();
                });
    }

    @Test
    public void shouldRollbackLedgerWhenDefaultWriterHitsDuplicateKey() {
        contextRunner.withUserConfiguration(OrderTransferConfiguration.class)
                .withPropertyValues("datatransfer.engine.max-retry-count=0")
                .run(context -> {
                    JdbcTemplate source = context.getBean("sourceJdbcTemplate", JdbcTemplate.class);
                    JdbcTemplate target = context.getBean("targetJdbcTemplate", JdbcTemplate.class);
                    source.execute("create table TEST_ORDER (ID integer primary key, NOTE text)");
                    target.execute("create table TEST_ORDER (ID integer primary key, NOTE text)");
                    source.update("insert into TEST_ORDER (ID,NOTE) values (?,?)", 1L, "new");
                    target.update("insert into TEST_ORDER (ID,NOTE) values (?,?)", 1L, "old");

                    TransferRequest request = new TransferRequest();
                    request.setTransferKey("order-target");
                    request.parameter("minId", 1L);
                    TaskExecuteResult result = context.getBean(TaskEngine.class).runTask(request);

                    assertThat(result.getTaskStatus()).isEqualTo(TaskStatus.FAILED);
                    assertThat(target.queryForObject(
                            "select NOTE from TEST_ORDER where ID=1", String.class)).isEqualTo("old");
                    ControlService controlService = context.getBean(ControlService.class);
                    Long batchId = controlService.listBatches(result.getTaskId()).get(0).getId();
                    assertThat(controlService.listItems(batchId)).isEmpty();
                });
    }

    @Test
    public void shouldBackOffWithoutBothNamedDataSources() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(KKCocaTransferAutoConfiguration.class))
                .withUserConfiguration(SourceDataSourceOnly.class)
                .run(context -> assertThat(context).doesNotHaveBean(TaskEngine.class));

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(KKCocaTransferAutoConfiguration.class))
                .withUserConfiguration(TargetDataSourceOnly.class)
                .run(context -> assertThat(context).doesNotHaveBean(TaskEngine.class));
    }

    @Test
    public void shouldBackOffWhenUserProvidesTaskEngine() {
        contextRunner.withUserConfiguration(ExistingTaskEngine.class).run(context -> {
            assertThat(context).hasSingleBean(TaskEngine.class);
            assertThat(context).doesNotHaveBean(ControlService.class);
        });
    }

    @Test
    public void shouldNotReplaceHostTransactionManager() {
        contextRunner.withUserConfiguration(HostTransactionManager.class).run(context -> {
            assertThat(context).hasBean("transactionManager");
            assertThat(context).hasBean("sourceTransactionManager");
            assertThat(context.getBean("transactionManager"))
                    .isSameAs(context.getBean(HostTransactionManager.class).transactionManager);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class SourceDataSourceOnly {
        @Bean(name = "sourceDataSource")
        DataSource sourceDataSource() {
            return sqliteDataSource("kkcoca-source-only");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TargetDataSourceOnly {
        @Bean(name = "targetDataSource")
        DataSource targetDataSource() {
            return sqliteDataSource("kkcoca-target-only");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ExistingTaskEngine {
        @Bean
        TaskEngine taskEngine() {
            return new TaskEngine();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class HostTransactionManager {
        private PlatformTransactionManager transactionManager;

        @Bean(name = "transactionManager")
        PlatformTransactionManager transactionManager(@org.springframework.beans.factory.annotation.Qualifier("sourceDataSource") DataSource dataSource) {
            transactionManager = new DataSourceTransactionManager(dataSource);
            return transactionManager;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TestDataSources {

        @Bean(name = "sourceDataSource")
        DataSource sourceDataSource() {
            return KKCocaTransferAutoConfigurationTest.sqliteDataSource("kkcoca-source");
        }

        @Bean(name = "targetDataSource")
        DataSource targetDataSource() {
            return KKCocaTransferAutoConfigurationTest.sqliteDataSource("kkcoca-target");
        }

        @Bean
        SmartInitializingSingleton controlTableInitializer(
                @Qualifier("sourceDataSource") DataSource sourceDataSource) {
            return () -> {
                ControlTableInitializer initializer = new ControlTableInitializer();
                initializer.setSourceDataSource(sourceDataSource);
                initializer.initializeSourceControlTables();
            };
        }

    }

    @Configuration(proxyBeanMethods = false)
    static class OrderTransferConfiguration {

        @Bean
        TransferInstance<OrderEntity> orderTransferInstance() {
            return createOrderTransferInstance(false);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CleanOrderTransferConfiguration {

        @Bean
        TransferInstance<OrderEntity> orderTransferInstance() {
            return createOrderTransferInstance(true);
        }
    }

    private static TransferInstance<OrderEntity> createOrderTransferInstance(final boolean cleanEnabled) {
            return new TransferInstance<OrderEntity>() {
                private final TransferObjectDefinition<OrderEntity> root = TransferObjectDefinition.of(
                        "Order", "TEST_ORDER", OrderEntity.class);
                private final TransferObjectRelation<OrderEntity, Void> relation =
                        TransferObjectRelation.relation(root);

                @Override
                public String key() {
                    return "order-target";
                }

                @Override
                public TransferObjectDefinition<OrderEntity> rootDefinition() {
                    return root;
                }

                @Override
                public TransferObjectRelation<OrderEntity, Void> definitionRelation() {
                    return relation;
                }

                @Override
                public boolean cleanEnabled() {
                    return cleanEnabled;
                }

                @Override
                public String buildRootIdSql(TransferRequest request) {
                    return "select ID from TEST_ORDER where ID >= :minId order by ID";
                }

                @Override
                public Map<String, Object> buildRootIdParameters(TransferRequest request) {
                    return Collections.<String, Object>singletonMap(
                            "minId", request.parameter("minId", Long.class));
                }
            };
    }

    @Configuration(proxyBeanMethods = false)
    static class RecursiveTransferConfiguration {

        @Bean
        TransferInstance<RecursiveRootEntity> recursiveTransferInstance() {
            return new TransferInstance<RecursiveRootEntity>() {
                private final TransferObjectDefinition<RecursiveRootEntity> root = TransferObjectDefinition.of(
                        "Root", "ROOT_OBJECT", RecursiveRootEntity.class);
                private final TransferObjectDefinition<RecursiveSubprocessEntity> subprocess = TransferObjectDefinition.of(
                        "Subprocess", "SUBPROCESS_OBJECT", RecursiveSubprocessEntity.class);
                private final TransferObjectRelation<RecursiveRootEntity, Void> relation = createRelation();

                @Override public String key() { return "recursive-target"; }
                @Override public TransferObjectDefinition<RecursiveRootEntity> rootDefinition() { return root; }
                @Override public TransferObjectRelation<RecursiveRootEntity, Void> definitionRelation() { return relation; }

                @Override
                public String buildRootIdSql(TransferRequest request) {
                    return "select ID from ROOT_OBJECT where ID=1 order by ID";
                }

                private TransferObjectRelation<RecursiveRootEntity, Void> createRelation() {
                    TransferObjectRelation<RecursiveRootEntity, Void> value =
                            TransferObjectRelation.relation(root);
                    value.children(subprocess, RecursiveRootEntity::getProcessId, "MAIN_PROCESS_ID")
                            .recursive(root, RecursiveSubprocessEntity::getProcessId, "PROCESS_ID")
                            .end();
                    return value;
                }
            };
        }
    }

    public static class OrderEntity extends TransferRecord {
    }

    public static class RecursiveRootEntity extends TransferRecord {
        public String getProcessId() { return getString("PROCESS_ID"); }
    }

    public static class RecursiveSubprocessEntity extends TransferRecord {
        public String getProcessId() { return getString("PROCESS_ID"); }
    }

    private static void createRecursiveTables(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.execute("create table ROOT_OBJECT (ID integer primary key, PROCESS_ID text)");
        jdbcTemplate.execute("create table SUBPROCESS_OBJECT "
                + "(ID integer primary key, MAIN_PROCESS_ID text, PROCESS_ID text)");
    }

    private static DataSource sqliteDataSource(String name) {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:file:" + name + "?mode=memory&cache=shared");
        dataSource.setSuppressClose(true);
        return dataSource;
    }
}
