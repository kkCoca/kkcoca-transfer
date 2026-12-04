package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.definition.TransferObjectDefinition;
import io.kkcoca.transfer.stage.sync.SyncWriteResult;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** PostgreSQL 不存在时写入策略测试。 */
public class PostgresqlInsertIfAbsentDialectTest {

    @Test
    public void existingRowsShouldBeLogicalSuccessWithoutUpdate() {
        List<String> sqls = new ArrayList<String>();
        InsertIfAbsentWriteContext context = context(500,
                parameters(3), (sql, batch) -> {
                    sqls.add(sql);
                    return new int[] { 1, 0, 1 };
                });

        SyncWriteResult result = new PostgresqlInsertIfAbsentDialect().write(context);

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(3, result.getWriteCount());
        Assert.assertEquals(Collections.singletonList(
                "insert into TEST_TABLE(ID)values(:ID) on conflict (ID) do nothing"), sqls);
    }

    @Test
    public void recordsShouldBeSplitByWriterBatchSize() {
        List<Integer> batchSizes = new ArrayList<Integer>();
        InsertIfAbsentWriteContext context = context(2,
                parameters(5), (sql, batch) -> {
                    batchSizes.add(batch.length);
                    return new int[batch.length];
                });

        SyncWriteResult result = new PostgresqlInsertIfAbsentDialect().write(context);

        Assert.assertFalse(result.hasFailure());
        Assert.assertEquals(5, result.getWriteCount());
        Assert.assertEquals(java.util.Arrays.asList(2, 2, 1), batchSizes);
    }

    @Test
    public void failedBatchShouldNotFallbackToDefaultDialect() {
        AtomicInteger executions = new AtomicInteger();
        InsertIfAbsentWriteContext context = context(2,
                parameters(3), (sql, batch) -> {
                    if (executions.getAndIncrement() == 1) {
                        throw new IllegalStateException("failed");
                    }
                    return new int[batch.length];
                });

        SyncWriteResult result = new PostgresqlInsertIfAbsentDialect().write(context);

        Assert.assertTrue(result.hasFailure());
        Assert.assertEquals(2, result.getWriteCount());
        Assert.assertEquals(2, executions.get());
    }

    private InsertIfAbsentWriteContext context(int batchSize,
            SqlParameterSource[] parameters,
            InsertIfAbsentWriteContext.BatchExecutor executor) {
        TransferObjectDefinition definition = TransferObjectDefinition.of(
                "TestObject", "TEST_TABLE", InsertIfAbsentTestRecord.class);
        return new InsertIfAbsentWriteContext(definition,
                "insert into TEST_TABLE(ID)values(:ID)",
                Collections.singletonList("ID"), parameters, batchSize, executor);
    }

    private SqlParameterSource[] parameters(int count) {
        SqlParameterSource[] parameters = new SqlParameterSource[count];
        for (int index = 0; index < count; index++) {
            parameters[index] = Mockito.mock(SqlParameterSource.class);
        }
        return parameters;
    }
}
