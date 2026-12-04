package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.TransferEngine;
import io.kkcoca.transfer.control.dao.BatchControlDao;
import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.dao.ItemControlDao;
import io.kkcoca.transfer.control.dao.TaskControlDao;
import io.kkcoca.transfer.control.init.ControlTableInitializer;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.database.DatabaseRuntime;
import io.kkcoca.transfer.database.bootstrap.supplement.TargetSchemaSupplementService;
import io.kkcoca.transfer.database.bootstrap.supplement.compare.DefaultSchemaComparator;
import io.kkcoca.transfer.database.bootstrap.supplement.execute.LiquibaseSchemaDifferenceApplier;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.DefaultSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.GbaseSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentEventPublisher;
import io.kkcoca.transfer.database.tuning.DatabaseTuningCoordinator;
import io.kkcoca.transfer.database.tuning.SourceDatabaseTuning;
import io.kkcoca.transfer.database.tuning.TargetDatabaseTuning;
import io.kkcoca.transfer.stage.clean.ObjectCleaner;
import io.kkcoca.transfer.stage.clean.transaction.CleanTransactionExecutor;
import io.kkcoca.transfer.stage.produce.JdbcRootIdStreamer;
import io.kkcoca.transfer.stage.produce.ProduceStage;
import io.kkcoca.transfer.stage.sync.transaction.SyncTransactionExecutor;
import io.kkcoca.transfer.stage.verify.Verifier;
import io.kkcoca.transfer.task.BatchClaimService;
import io.kkcoca.transfer.task.BatchExecutor;
import io.kkcoca.transfer.task.CleanModeResolver;
import io.kkcoca.transfer.task.TaskEngine;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 锁定 Engine 对宿主承诺的最小自动配置与退让契约。 */
public class TransferAutoConfigurationContractTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KKCocaTransferAutoConfiguration.class))
            .withUserConfiguration(TestDataSources.class);

    /** 验证默认引擎装配使用新批次领取服务 Bean，且不暴露旧 Bean 名。 */
    @Test
    public void shouldCreateCompleteDefaultEngineBehindPublicFacade() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(TransferEngine.class);
            assertThat(context).hasSingleBean(TaskEngine.class);
            assertThat(context).doesNotHaveBean(ProduceStage.class);
            assertThat(context).doesNotHaveBean("produceStage");
            assertThat(context).doesNotHaveBean("producerService");
            assertThat(context).doesNotHaveBean(BatchClaimService.class);
            assertThat(context).doesNotHaveBean("batchClaimService");
            assertThat(context).doesNotHaveBean("batchQueue");
            assertThat(context).hasSingleBean(BatchExecutor.class);
            assertThat(context).doesNotHaveBean("cleanScheduler");
            assertThat(context).doesNotHaveBean("relatedDataTransferExecutor");
            assertThat(context).hasSingleBean(ControlService.class);
            assertThat(context).hasSingleBean(DatabaseRuntime.class);
            assertThat(context).hasBean("sourceJdbcTemplate");
            assertThat(context).hasBean("targetJdbcTemplate");
            assertThat(context).hasBean("sourceTransactionManager");
            assertThat(context).hasBean("targetTransactionManager");
            assertThat(context).doesNotHaveBean("dataTransferCleanExecutor");
            assertThat(context).doesNotHaveBean("dataTransferBatchExecutionExecutor");
            assertThat(context).doesNotHaveBean("transactionManager");
        });
    }

    @Test
    public void shouldKeepInternalCollaboratorsOutOfSpringBeanGraph() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean(TaskControlDao.class);
            assertThat(context).doesNotHaveBean(BatchControlDao.class);
            assertThat(context).doesNotHaveBean(ItemControlDao.class);
            assertThat(context).doesNotHaveBean(IndexControlDao.class);
            assertThat(context).doesNotHaveBean(ControlTableInitializer.class);
            assertThat(context).doesNotHaveBean(RootIdsCodec.class);
            assertThat(context).doesNotHaveBean(JdbcRootIdStreamer.class);
            assertThat(context).doesNotHaveBean(ProduceStage.class);
            assertThat(context).doesNotHaveBean(BatchClaimService.class);
            assertThat(context).doesNotHaveBean(SyncTransactionExecutor.class);
            assertThat(context).doesNotHaveBean(CleanTransactionExecutor.class);
            assertThat(context).doesNotHaveBean(Verifier.class);
            assertThat(context).doesNotHaveBean(ObjectCleaner.class);
            assertThat(context).doesNotHaveBean(CleanModeResolver.class);
            assertThat(context).doesNotHaveBean(SourceDatabaseTuning.class);
            assertThat(context).doesNotHaveBean(TargetDatabaseTuning.class);
            assertThat(context).doesNotHaveBean(DatabaseTuningCoordinator.class);
            assertThat(context).doesNotHaveBean(DatabaseEnvironmentEventPublisher.class);
            assertThat(context).doesNotHaveBean(DefaultSchemaNormalizer.class);
            assertThat(context).doesNotHaveBean(GbaseSchemaNormalizer.class);
            assertThat(context).doesNotHaveBean(DefaultSchemaComparator.class);
            assertThat(context).doesNotHaveBean(LiquibaseSchemaDifferenceApplier.class);
        });
    }

    @Test
    public void shouldBackOffTheWholeEngineWhenHostProvidesTaskEngine() {
        contextRunner.withUserConfiguration(ExistingTaskEngine.class).run(context -> {
            assertThat(context).hasSingleBean(TaskEngine.class);
            assertThat(context).doesNotHaveBean(ControlService.class);
            assertThat(context).doesNotHaveBean(DatabaseRuntime.class);
            assertThat(context).doesNotHaveBean("transferInstanceRegistry");
        });
    }

    @Test
    public void shouldKeepInternalEngineWhenHostProvidesTransferEngineFacade() {
        contextRunner.withUserConfiguration(ExistingTransferEngine.class).run(context -> {
            assertThat(context).hasSingleBean(TaskEngine.class);
            assertThat(context).hasSingleBean(ControlService.class);
        });
    }

    @Test
    public void shouldUseFrameworkSchemaNormalizerAdapterWhenHostProvidesAnotherNormalizer() {
        contextRunner.withUserConfiguration(ExistingSchemaNormalizer.class).run(context -> {
            assertThat(context).hasSingleBean(TargetSchemaSupplementService.class);
            assertThat(context).hasBean("schemaNormalizerAdapter");
            assertThat(context).hasBean("hostSchemaNormalizer");
        });
    }

    @Test
    public void shouldKeepAutoConfigurationOrganizedByFourResponsibilityDomains() {
        File packageDirectory = new File("src/main/java/io/kkcoca/transfer/autoconfigure");
        String[] javaFiles = packageDirectory.list((directory, name) -> name.endsWith(".java"));

        assertThat(javaFiles).isNotNull();
        Set<String> actualFiles = new HashSet<String>(Arrays.asList(javaFiles));
        assertThat(actualFiles).containsExactlyInAnyOrder(
                "KKCocaTransferAutoConfiguration.java",
                "TransferDatabaseConfiguration.java",
                "TransferControlConfiguration.java",
                "TransferExecutionConfiguration.java");

        Import importedConfigurations = KKCocaTransferAutoConfiguration.class.getAnnotation(Import.class);
        assertThat(importedConfigurations).isNotNull();
        assertThat(importedConfigurations.value()).containsExactly(
                TransferDatabaseConfiguration.class,
                TransferControlConfiguration.class,
                TransferExecutionConfiguration.class);
    }

    @Configuration(proxyBeanMethods = false)
    static class TestDataSources {

        @Bean(name = "sourceDataSource")
        DataSource sourceDataSource() {
            return dataSource("kkcoca-contract-source");
        }

        @Bean(name = "targetDataSource")
        DataSource targetDataSource() {
            return dataSource("kkcoca-contract-target");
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
    static class ExistingTransferEngine {

        @Bean
        TransferEngine transferEngine() {
            return org.mockito.Mockito.mock(TransferEngine.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class ExistingSchemaNormalizer {

        @Bean
        SchemaNormalizer hostSchemaNormalizer() {
            return org.mockito.Mockito.mock(SchemaNormalizer.class);
        }
    }

    private static DataSource dataSource(String name) {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource();
        dataSource.setDriverClassName("org.sqlite.JDBC");
        dataSource.setUrl("jdbc:sqlite:file:" + name + "?mode=memory&cache=shared");
        dataSource.setSuppressClose(true);
        return dataSource;
    }
}
