package io.kkcoca.transfer.autoconfigure;

import io.kkcoca.transfer.TransferInstance;
import io.kkcoca.transfer.control.service.ControlService;
import io.kkcoca.transfer.database.DatabaseRuntime;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.properties.EngineProperties;
import io.kkcoca.transfer.stage.clean.DefaultObjectCleaner;
import io.kkcoca.transfer.stage.clean.ItemCleanExecutor;
import io.kkcoca.transfer.stage.clean.ObjectCleaner;
import io.kkcoca.transfer.stage.clean.transaction.CleanTransactionExecutor;
import io.kkcoca.transfer.stage.produce.JdbcRootIdStreamer;
import io.kkcoca.transfer.stage.produce.ProduceStage;
import io.kkcoca.transfer.stage.sync.DefaultSyncReader;
import io.kkcoca.transfer.stage.sync.DefaultSyncWriter;
import io.kkcoca.transfer.stage.sync.SyncReader;
import io.kkcoca.transfer.stage.sync.SyncWriter;
import io.kkcoca.transfer.stage.sync.transaction.SyncTransactionExecutor;
import io.kkcoca.transfer.stage.verify.DefaultVerifier;
import io.kkcoca.transfer.stage.verify.Verifier;
import io.kkcoca.transfer.task.BatchClaimService;
import io.kkcoca.transfer.task.BatchExecutor;
import io.kkcoca.transfer.task.CleanModeResolver;
import io.kkcoca.transfer.task.TaskEngine;
import io.kkcoca.transfer.task.TaskWindowScheduler;
import io.kkcoca.transfer.TransferInstanceRegistry;
import io.kkcoca.transfer.util.RootIdsCodec;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.util.List;
import java.util.Objects;

/** 装配从业务转储定义到Task完成的完整执行链和公开入口。 */
@Configuration(proxyBeanMethods = false)
class TransferExecutionConfiguration {

    private static final int DEFAULT_MAX_CLAIM_COUNT = 8;

    @Bean
    TransferInstanceRegistry transferInstanceRegistry(List<TransferInstance<?>> transferInstances) {
        return new TransferInstanceRegistry(transferInstances);
    }

    @Bean
    SyncReader syncReader(@Qualifier("sourceDataSource") DataSource sourceDataSource, DatabaseResolver databaseResolver) {
        return new DefaultSyncReader(sourceDataSource, databaseResolver);
    }

    @Bean
    @Primary
    SyncWriter syncWriter(@Qualifier("targetDataSource") DataSource targetDataSource, EngineProperties properties, DatabaseResolver databaseResolver,
                          @Qualifier("targetTransactionManager") PlatformTransactionManager targetTransactionManager) {
        return new DefaultSyncWriter(targetDataSource, resolveWriterJdbcBatchSize(properties), databaseResolver, targetTransactionManager);
    }

    @Bean(destroyMethod = "shutdown")
    ItemCleanExecutor itemCleanExecutor(ControlService controlService,
            @Qualifier("sourceDataSource") DataSource sourceDataSource,
            @Qualifier("sourceTransactionManager") PlatformTransactionManager sourceTransactionManager,
            TransferInstanceRegistry transferInstanceRegistry, EngineProperties properties) {
        ObjectCleaner objectCleaner = new DefaultObjectCleaner(sourceDataSource,
                transferInstanceRegistry.definitions(), resolveCleanBatchSize(properties),
                resolveCleanJdbcQueryTimeoutSeconds(properties));
        CleanTransactionExecutor cleanTransactionExecutor = new CleanTransactionExecutor(sourceTransactionManager);
        return new ItemCleanExecutor(controlService, objectCleaner, cleanTransactionExecutor,
                resolveCleanTransactionSize(properties), resolveCleanThreadNum(properties),
                createCleanModeResolver(transferInstanceRegistry, properties),
                resolveCleanTimeoutMinutes(properties));
    }

    @Bean(destroyMethod = "shutdown")
    BatchExecutor batchExecutor(ControlService controlService,
            ItemCleanExecutor itemCleanExecutor,
            TransferInstanceRegistry transferInstanceRegistry,
            SyncReader syncReader, SyncWriter syncWriter,
            @Qualifier("sourceTransactionManager") PlatformTransactionManager sourceTransactionManager,
            @Qualifier("targetTransactionManager") PlatformTransactionManager targetTransactionManager,
            EngineProperties properties) {
        Verifier verifier = new DefaultVerifier(controlService);
        SyncTransactionExecutor transactionExecutor = new SyncTransactionExecutor(sourceTransactionManager, targetTransactionManager);
        return new BatchExecutor(controlService, verifier, transactionExecutor,
                itemCleanExecutor, createCleanModeResolver(transferInstanceRegistry, properties),
                transferInstanceRegistry, new RootIdsCodec(), syncReader, syncWriter,
                resolveThreadNum(properties), resolveBatchTimeoutMinutes(properties));
    }

    @Bean(destroyMethod = "shutdown")
    TaskEngine taskEngine(BatchExecutor batchExecutor,
            ControlService controlService, ItemCleanExecutor itemCleanExecutor,
            TransferInstanceRegistry transferInstanceRegistry,
            @Qualifier("sourceDataSource") DataSource sourceDataSource,
            EngineProperties properties) {
        TaskEngine engine = new TaskEngine();
        engine.setProduceStage(createProduceStage(controlService, transferInstanceRegistry, sourceDataSource, properties));
        engine.setBatchClaimService(createBatchClaimService(controlService, properties));
        engine.setBatchExecutor(batchExecutor);
        engine.setControlService(controlService);
        engine.setItemCleanExecutor(itemCleanExecutor);
        engine.setCleanModeResolver(createCleanModeResolver(transferInstanceRegistry, properties));
        engine.setMaxRetryCount(properties.getMaxRetryCount());
        engine.setRunningTimeoutMinutes(properties.getRunningTimeoutMinutes());
        engine.setCleaningTimeoutMinutes(properties.getRunningTimeoutMinutes());
        return engine;
    }

    @Bean(destroyMethod = "shutdown")
    TaskWindowScheduler taskWindowScheduler(TaskEngine taskEngine, DatabaseRuntime databaseRuntime) {
        TaskWindowScheduler scheduler = new TaskWindowScheduler();
        scheduler.setTaskEngine(taskEngine);
        scheduler.setDatabaseRuntime(databaseRuntime);
        return scheduler;
    }

    private ProduceStage createProduceStage(ControlService controlService,
            TransferInstanceRegistry transferInstanceRegistry, DataSource sourceDataSource,
            EngineProperties properties) {
        JdbcRootIdStreamer rootIdStreamer = new JdbcRootIdStreamer(sourceDataSource);
        rootIdStreamer.setFetchSize(properties.getRootBatchSize());
        ProduceStage produceStage = new ProduceStage();
        produceStage.setControlService(controlService);
        produceStage.setRootIdsCodec(new RootIdsCodec());
        produceStage.setTransferInstanceRegistry(transferInstanceRegistry);
        produceStage.setRootIdStreamer(rootIdStreamer);
        produceStage.setDefaultBatchSize(properties.getRootBatchSize());
        return produceStage;
    }

    private BatchClaimService createBatchClaimService(ControlService controlService,
            EngineProperties properties) {
        BatchClaimService service = new BatchClaimService();
        service.setControlService(controlService);
        service.setMaxRetryCount(properties.getMaxRetryCount());
        service.setRunningTimeoutMinutes(properties.getRunningTimeoutMinutes());
        service.setMaxClaimCount(resolveMaxClaimCount(properties));
        return service;
    }

    private CleanModeResolver createCleanModeResolver(TransferInstanceRegistry transferInstanceRegistry,
            EngineProperties properties) {
        return new CleanModeResolver(transferInstanceRegistry.definitions(), properties);
    }

    private int resolveWriterJdbcBatchSize(EngineProperties properties) {
        Integer writerJdbcBatchSize = properties.getWriterJdbcBatchSize();
        return Objects.isNull(writerJdbcBatchSize) || writerJdbcBatchSize < 1
                ? DefaultSyncWriter.DEFAULT_JDBC_BATCH_SIZE : writerJdbcBatchSize;
    }

    private int resolveThreadNum(EngineProperties properties) {
        Integer threadNum = properties.getSyncThreads();
        return Objects.isNull(threadNum) || threadNum < 1 ? 1 : threadNum;
    }

    /** 每轮领取量不得超过BatchExecutor线程容量，避免已领取Batch排队至超时。 */
    private int resolveMaxClaimCount(EngineProperties properties) {
        Integer configured = properties.getMaxClaimCount();
        int maxClaimCount = Objects.isNull(configured) || configured < 1
                ? DEFAULT_MAX_CLAIM_COUNT : configured.intValue();
        return Math.min(maxClaimCount, resolveThreadNum(properties));
    }

    private int resolveBatchTimeoutMinutes(EngineProperties properties) {
        Integer timeoutMinutes = properties.getRunningTimeoutMinutes();
        return Objects.isNull(timeoutMinutes) ? 60 : timeoutMinutes;
    }

    private int resolveCleanBatchSize(EngineProperties properties) {
        Integer cleanBatchSize = properties.getCleanDeleteBatchSize();
        return Objects.isNull(cleanBatchSize) || cleanBatchSize < 1 ? 500 : cleanBatchSize.intValue();
    }

    private int resolveCleanJdbcQueryTimeoutSeconds(EngineProperties properties) {
        Integer queryTimeoutSeconds = properties.getCleanQueryTimeoutSeconds();
        return Objects.isNull(queryTimeoutSeconds) || queryTimeoutSeconds < 1
                ? 0 : queryTimeoutSeconds.intValue();
    }

    private int resolveCleanTransactionSize(EngineProperties properties) {
        Integer cleanTransactionSize = properties.getCleanTransactionSize();
        return Objects.isNull(cleanTransactionSize) || cleanTransactionSize < 1
                ? 5000 : cleanTransactionSize.intValue();
    }

    private int resolveCleanThreadNum(EngineProperties properties) {
        Integer cleanThreadNum = properties.getCleanThreads();
        return Objects.isNull(cleanThreadNum) || cleanThreadNum < 1 ? 1 : cleanThreadNum;
    }

    private int resolveCleanTimeoutMinutes(EngineProperties properties) {
        Integer timeoutMinutes = properties.getRunningTimeoutMinutes();
        return Objects.isNull(timeoutMinutes) || timeoutMinutes < 1 ? 60 : timeoutMinutes;
    }
}
