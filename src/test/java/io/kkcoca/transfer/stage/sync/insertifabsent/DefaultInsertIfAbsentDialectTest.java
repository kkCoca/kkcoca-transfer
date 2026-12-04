package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

/** 默认不存在时写入策略测试。 */
public class DefaultInsertIfAbsentDialectTest {

    @Test
    public void duplicateKeyShouldBeCountedAsSuccess() {
        SqlParameterSource first = Mockito.mock(SqlParameterSource.class);
        SqlParameterSource second = Mockito.mock(SqlParameterSource.class);
        AtomicInteger executions = new AtomicInteger();
        InsertIfAbsentWriteContext context = context(
                new SqlParameterSource[] { first, second }, (sql, parameters) -> {
                    if (executions.getAndIncrement() == 1) {
                        throw new DuplicateKeyException("duplicate");
                    }
                    return new int[] { 1 };
                });

        SyncWriteResult result = new DefaultInsertIfAbsentDialect().write(context);

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(2, result.getWriteCount());
        Assert.assertEquals(2, executions.get());
    }

    @Test
    public void nonDuplicateFailureShouldKeepCompletedWriteCount() {
        SqlParameterSource first = Mockito.mock(SqlParameterSource.class);
        SqlParameterSource second = Mockito.mock(SqlParameterSource.class);
        AtomicInteger executions = new AtomicInteger();
        InsertIfAbsentWriteContext context = context(
                new SqlParameterSource[] { first, second }, (sql, parameters) -> {
                    if (executions.getAndIncrement() == 1) {
                        throw new IllegalStateException("failed");
                    }
                    return new int[] { 1 };
                });

        SyncWriteResult result = new DefaultInsertIfAbsentDialect().write(context);

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(1, result.getWriteCount());
        Assert.assertEquals("ColSummary写入失败：IllegalStateException", result.getFailReason());
    }

    @Test
    public void batchSizeShouldRemainOneForCompatibility() {
        Assert.assertEquals(1, new DefaultInsertIfAbsentDialect().resolveBatchSize(5000));
    }

    private InsertIfAbsentWriteContext context(SqlParameterSource[] parameters,
            InsertIfAbsentWriteContext.BatchExecutor executor) {
        TransferObjectDefinition definition = TransferObjectDefinition.of(
                "ColSummary", "COL_SUMMARY", InsertIfAbsentTestRecord.class);
        return new InsertIfAbsentWriteContext(definition,
                "insert into COL_SUMMARY(ID)values(:ID)",
                Collections.singletonList("ID"), parameters, 5000, executor);
    }
}
