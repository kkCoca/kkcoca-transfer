package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.test.StubDataSource;
import io.kkcoca.transfer.test.TestTransferRecord;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.util.Collections;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/** DefaultSyncWriter 路由和独立事务幂等策略测试。 */
public class DefaultSyncWriterRoutingTest {

    @Test
    public void duplicateKeyDefinitionShouldCommitRequiresNewTransaction() {
        RecordingTransactionManager transactionManager = new RecordingTransactionManager();
        DefaultSyncWriter writer = writer(transactionManager);
        TransferObjectDefinition definition = duplicateDefinition("TestTransferRecord", "COL_SUMMARY");

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                definition, Collections.<TestTransferRecord>emptyList()));

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW,
                transactionManager.getPropagationBehavior());
        Assert.assertEquals(1, transactionManager.getCommitCount());
        Assert.assertEquals(0, transactionManager.getRollbackCount());
    }

    @Test
    public void duplicateKeyWriteFailureShouldRollbackIndependentTransaction() {
        RecordingTransactionManager transactionManager = new RecordingTransactionManager();
        DefaultSyncWriter writer = writer(transactionManager);
        TestTransferRecord record = new TestTransferRecord();
        record.setId(1L);

        SyncWriteResult result = writer.write(SyncWriteRequest.of(
                duplicateDefinition("TestTransferRecord", "COL_SUMMARY"),
                Collections.singletonList(record)));

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(0, transactionManager.getCommitCount());
        Assert.assertEquals(1, transactionManager.getRollbackCount());
    }

    @Test
    public void sameObjectTypeShouldSerializeIndependentTransactions() throws Exception {
        ConcurrentTransactionManager transactionManager = new ConcurrentTransactionManager();
        DefaultSyncWriter writer = writer(transactionManager);
        SyncWriteRequest request = SyncWriteRequest.of(
                duplicateDefinition("Shared", "SHARED_OBJECT"),
                Collections.<TestTransferRecord>emptyList());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<SyncWriteResult> first = executor.submit(() -> writer.write(request));
            Future<SyncWriteResult> second = executor.submit(() -> writer.write(request));
            Assert.assertFalse(first.get(5, TimeUnit.SECONDS).hasFailure());
            Assert.assertFalse(second.get(5, TimeUnit.SECONDS).hasFailure());
            Assert.assertEquals(1, transactionManager.getMaximumConcurrentTransactions());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void differentObjectTypesShouldRemainConcurrent() throws Exception {
        ConcurrentTransactionManager transactionManager = new ConcurrentTransactionManager();
        DefaultSyncWriter writer = writer(transactionManager);
        SyncWriteRequest firstRequest = SyncWriteRequest.of(
                duplicateDefinition("SharedA", "SHARED_A"), Collections.<TestTransferRecord>emptyList());
        SyncWriteRequest secondRequest = SyncWriteRequest.of(
                duplicateDefinition("SharedB", "SHARED_B"), Collections.<TestTransferRecord>emptyList());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<SyncWriteResult> first = executor.submit(() -> writer.write(firstRequest));
            Future<SyncWriteResult> second = executor.submit(() -> writer.write(secondRequest));
            Assert.assertFalse(first.get(5, TimeUnit.SECONDS).hasFailure());
            Assert.assertFalse(second.get(5, TimeUnit.SECONDS).hasFailure());
            Assert.assertEquals(2, transactionManager.getMaximumConcurrentTransactions());
        } finally {
            executor.shutdownNow();
        }
    }

    private DefaultSyncWriter writer(AbstractPlatformTransactionManager transactionManager) {
        return new DefaultSyncWriter(new StubDataSource(),
                DefaultSyncWriter.DEFAULT_JDBC_BATCH_SIZE, null, transactionManager);
    }

    private TransferObjectDefinition duplicateDefinition(String objectType, String tableName) {
        return TransferObjectDefinition.of(objectType, tableName, TestTransferRecord.class)
                .withDuplicateKeyAsSuccess();
    }

    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private int propagationBehavior;
        private int commitCount;
        private int rollbackCount;

        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            propagationBehavior = definition.getPropagationBehavior();
        }
        @Override protected void doCommit(DefaultTransactionStatus status) { commitCount++; }
        @Override protected void doRollback(DefaultTransactionStatus status) { rollbackCount++; }
        private int getPropagationBehavior() { return propagationBehavior; }
        private int getCommitCount() { return commitCount; }
        private int getRollbackCount() { return rollbackCount; }
    }

    private static final class ConcurrentTransactionManager extends AbstractPlatformTransactionManager {
        private final AtomicInteger activeTransactions = new AtomicInteger();
        private final AtomicInteger maximumConcurrentTransactions = new AtomicInteger();
        private final CyclicBarrier concurrentBeginBarrier = new CyclicBarrier(2);

        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            int active = activeTransactions.incrementAndGet();
            maximumConcurrentTransactions.accumulateAndGet(active, Math::max);
            try {
                concurrentBeginBarrier.await(300, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (BrokenBarrierException | TimeoutException ignored) {
                // 同对象串行时首个事务超时；不同对象并发时同时越过屏障。
            }
        }
        @Override protected void doCommit(DefaultTransactionStatus status) {
            activeTransactions.decrementAndGet();
        }
        @Override protected void doRollback(DefaultTransactionStatus status) {
            activeTransactions.decrementAndGet();
        }
        private int getMaximumConcurrentTransactions() {
            return maximumConcurrentTransactions.get();
        }
    }
}
