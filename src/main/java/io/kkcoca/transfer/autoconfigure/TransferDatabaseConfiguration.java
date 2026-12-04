package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.init.ControlTableInitializer;
import io.kkcoca.transfer.database.DatabaseRuntime;
import io.kkcoca.transfer.database.DefaultDatabaseRuntime;
import io.kkcoca.transfer.database.bootstrap.standard.TargetDatabaseInitializer;
import io.kkcoca.transfer.database.bootstrap.supplement.TargetSchemaSupplementService;
import io.kkcoca.transfer.database.bootstrap.supplement.compare.DefaultSchemaComparator;
import io.kkcoca.transfer.database.bootstrap.supplement.execute.LiquibaseSchemaDifferenceApplier;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.DefaultSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.GbaseSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizerAdapter;
import io.kkcoca.transfer.database.connection.DatabaseConnectionManager;
import io.kkcoca.transfer.database.connection.ExternalDataSourceConnectionManager;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentChangedListener;
import io.kkcoca.transfer.database.event.DatabaseEnvironmentEventPublisher;
import io.kkcoca.transfer.database.event.DefaultDatabaseEnvironmentEventPublisher;
import io.kkcoca.transfer.database.tuning.DatabaseTuningCoordinator;
import io.kkcoca.transfer.database.tuning.SourceDatabaseTuning;
import io.kkcoca.transfer.database.tuning.TargetDatabaseTuning;
import io.kkcoca.transfer.database.tuning.source.PostgresqlSourceDatabaseTuning;
import io.kkcoca.transfer.database.tuning.source.SourceDatabaseTuningStrategy;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.task.TaskWindowScheduler;
import io.kkcoca.transfer.task.TransferEngineInitializer;
import io.kkcoca.transfer.util.IdService;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.util.List;

/** 装配 Engine 的数据库连接、识别、结构处理、生命周期和调优能力。 */
@Configuration(proxyBeanMethods = false)
class TransferDatabaseConfiguration {

    @Bean(name = "sourceJdbcTemplate")
    @ConditionalOnMissingBean(name = "sourceJdbcTemplate")
    JdbcTemplate sourceJdbcTemplate(@Qualifier("sourceDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean(name = "targetJdbcTemplate")
    @ConditionalOnMissingBean(name = "targetJdbcTemplate")
    JdbcTemplate targetJdbcTemplate(@Qualifier("targetDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean(name = "sourceTransactionManager")
    @ConditionalOnMissingBean(name = "sourceTransactionManager")
    PlatformTransactionManager sourceTransactionManager(@Qualifier("sourceDataSource") DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    @Bean(name = "targetTransactionManager")
    @ConditionalOnMissingBean(name = "targetTransactionManager")
    PlatformTransactionManager targetTransactionManager(@Qualifier("targetDataSource") DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    @Bean
    @ConditionalOnMissingBean(DatabaseConnectionManager.class)
    ExternalDataSourceConnectionManager databaseConnectionManager(@Qualifier("sourceDataSource") DataSource source, @Qualifier("targetDataSource") DataSource target) {
        return new ExternalDataSourceConnectionManager(source, target);
    }

    /**
     * 默认外部双数据源场景的运行态启动器。
     *
     * <p>必须与 {@code databaseConnectionManager} 同配置类且声明在其后：同类按声明顺序评估条件，
     * 保证 {@code @ConditionalOnBean} 能可靠看到默认连接管理器。宿主以自定义
     * {@link DatabaseConnectionManager} 替换默认实现时，EDCM 缺席，本初始化器随之关闭，
     * 数据库运行环境初始化交由宿主自行负责。</p>
     */
    @Bean
    @ConditionalOnBean(ExternalDataSourceConnectionManager.class)
    SmartInitializingSingleton externalDataSourceRuntimeInitializer(DatabaseRuntime databaseRuntime,
            TaskWindowScheduler taskWindowScheduler) {
        return new TransferEngineInitializer(databaseRuntime, taskWindowScheduler);
    }

    @Bean
    DatabaseResolver databaseResolver() {
        return new DatabaseResolver();
    }

    @Bean
    SchemaNormalizer schemaNormalizerAdapter() {
        SchemaNormalizerAdapter adapter = new SchemaNormalizerAdapter();
        adapter.setDefaultNormalizer(new DefaultSchemaNormalizer());
        adapter.register(DatabaseType.GBASE, new GbaseSchemaNormalizer());
        return adapter;
    }

    @Bean
    TargetSchemaSupplementService targetSchemaSupplementService(DatabaseResolver databaseResolver, @Qualifier("schemaNormalizerAdapter") SchemaNormalizer schemaNormalizer) {
        TargetSchemaSupplementService supplementService = new TargetSchemaSupplementService();
        supplementService.setDatabaseResolver(databaseResolver);
        supplementService.setSchemaNormalizer(schemaNormalizer);
        supplementService.setSchemaComparator(new DefaultSchemaComparator());
        supplementService.setSchemaDifferenceApplier(new LiquibaseSchemaDifferenceApplier());
        return supplementService;
    }

    @Bean
    PostgresqlSourceDatabaseTuning postgresqlSourceDatabaseTuning(@Qualifier("sourceJdbcTemplate") JdbcTemplate sourceJdbcTemplate) {
        return new PostgresqlSourceDatabaseTuning(sourceJdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean(TargetDatabaseInitializer.class)
    TargetDatabaseInitializer targetDatabaseInitializer() {
        return new TargetDatabaseInitializer();
    }

    @Bean
    DatabaseRuntime databaseRuntime(DatabaseConnectionManager connectionManager,
            TargetDatabaseInitializer targetDatabaseInitializer,
            @Qualifier("sourceDataSource") DataSource sourceDataSource,
            @Qualifier("targetDataSource") DataSource targetDataSource,
            @Qualifier("sourceJdbcTemplate") JdbcTemplate sourceJdbcTemplate,
            @Qualifier("targetJdbcTemplate") JdbcTemplate targetJdbcTemplate,
            DatabaseResolver databaseResolver,
            @Qualifier("schemaNormalizerAdapter") SchemaNormalizer schemaNormalizer,
            TransferInstanceRegistry transferInstanceRegistry, IdService idService,
            List<SourceDatabaseTuningStrategy> strategies,
            List<DatabaseEnvironmentChangedListener> listeners) {
        ControlTableInitializer controlTableInitializer = createControlTableInitializer(sourceDataSource);
        TargetDatabaseTuning targetTuning = createTargetDatabaseTuning(
                sourceJdbcTemplate, targetDataSource, targetJdbcTemplate, databaseResolver,
                schemaNormalizer, transferInstanceRegistry, idService);
        DatabaseTuningCoordinator tuningCoordinator = createTuningCoordinator(
                sourceDataSource, databaseResolver, strategies, targetTuning);
        DatabaseEnvironmentEventPublisher eventPublisher =
                new DefaultDatabaseEnvironmentEventPublisher(listeners);
        return new DefaultDatabaseRuntime(connectionManager, controlTableInitializer,
                targetDatabaseInitializer, tuningCoordinator, eventPublisher);
    }

    private ControlTableInitializer createControlTableInitializer(DataSource sourceDataSource) {
        ControlTableInitializer initializer = new ControlTableInitializer();
        initializer.setSourceDataSource(sourceDataSource);
        return initializer;
    }

    private TargetDatabaseTuning createTargetDatabaseTuning(JdbcTemplate sourceJdbcTemplate,
            DataSource targetDataSource, JdbcTemplate targetJdbcTemplate,
            DatabaseResolver databaseResolver, SchemaNormalizer schemaNormalizer,
            TransferInstanceRegistry transferInstanceRegistry, IdService idService) {
        IndexControlDao indexControlDao = new IndexControlDao();
        indexControlDao.setJdbcTemplate(sourceJdbcTemplate);
        indexControlDao.setIdService(idService);

        return new TargetDatabaseTuning(indexControlDao, targetDataSource, targetJdbcTemplate,
                databaseResolver, schemaNormalizer, transferInstanceRegistry.definitions());
    }

    private DatabaseTuningCoordinator createTuningCoordinator(DataSource sourceDataSource,
            DatabaseResolver databaseResolver, List<SourceDatabaseTuningStrategy> strategies,
            TargetDatabaseTuning targetTuning) {
        SourceDatabaseTuning sourceTuning = new SourceDatabaseTuning(
                sourceDataSource, databaseResolver, strategies, null);
        return new DatabaseTuningCoordinator(sourceTuning, targetTuning);
    }
}
