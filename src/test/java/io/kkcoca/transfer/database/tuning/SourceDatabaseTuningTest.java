package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.tuning.source.SourceDatabaseTuningStrategy;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;

import javax.sql.DataSource;
import java.util.Arrays;
import java.util.Collections;

/** 源库数据库类型调优路由测试。 */
public class SourceDatabaseTuningTest {

    @Test
    public void noArgTuningShouldRemainNoOp() {
        Assert.assertTrue(new SourceDatabaseTuning().apply().isSuccess());
    }

    @Test
    public void applyShouldRouteCurrentDatabaseType() {
        DataSource dataSource = Mockito.mock(DataSource.class);
        DatabaseResolver resolver = Mockito.mock(DatabaseResolver.class);
        SourceDatabaseTuningStrategy strategy = Mockito.mock(SourceDatabaseTuningStrategy.class);
        Mockito.when(resolver.resolve(dataSource)).thenReturn(DatabaseType.POSTGRESQL);
        Mockito.when(strategy.supports(DatabaseType.POSTGRESQL)).thenReturn(true);
        Mockito.when(strategy.apply()).thenReturn(DatabaseTuningResult.success("applied"));

        DatabaseTuningResult result = new SourceDatabaseTuning(dataSource, resolver,
                Collections.singletonList(strategy)).apply();

        Assert.assertTrue(result.isSuccess());
        Mockito.verify(strategy).apply();
    }

    @Test
    public void strategyFailureShouldNotBlockDispatch() {
        DataSource dataSource = Mockito.mock(DataSource.class);
        DatabaseResolver resolver = Mockito.mock(DatabaseResolver.class);
        SourceDatabaseTuningStrategy strategy = Mockito.mock(SourceDatabaseTuningStrategy.class);
        Mockito.when(resolver.resolve(dataSource)).thenReturn(DatabaseType.POSTGRESQL);
        Mockito.when(strategy.supports(DatabaseType.POSTGRESQL)).thenReturn(true);
        Mockito.when(strategy.apply()).thenReturn(DatabaseTuningResult.failure("permission denied"));

        DatabaseTuningResult result = new SourceDatabaseTuning(dataSource, resolver,
                Collections.singletonList(strategy)).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertEquals("permission denied", result.getMessage());
    }

    @Test
    public void unsupportedDatabaseShouldRemainNoOp() {
        DataSource dataSource = Mockito.mock(DataSource.class);
        DatabaseResolver resolver = Mockito.mock(DatabaseResolver.class);
        Mockito.when(resolver.resolve(dataSource)).thenReturn(DatabaseType.ORACLE);

        DatabaseTuningResult result = new SourceDatabaseTuning(dataSource, resolver,
                Collections.<SourceDatabaseTuningStrategy>emptyList()).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("ORACLE"));
    }

    @Test
    public void applyShouldRunCommonIndexTuningWithoutDatabaseSpecificStrategy() {
        DataSource dataSource = Mockito.mock(DataSource.class);
        DatabaseResolver resolver = Mockito.mock(DatabaseResolver.class);
        DatabaseTuning sourceIndexTuning = Mockito.mock(DatabaseTuning.class);
        Mockito.when(resolver.resolve(dataSource)).thenReturn(DatabaseType.VASTBASE);
        Mockito.when(sourceIndexTuning.apply()).thenReturn(DatabaseTuningResult.success("index applied"));

        DatabaseTuningResult result = new SourceDatabaseTuning(dataSource, resolver,
                Collections.<SourceDatabaseTuningStrategy>emptyList(), sourceIndexTuning).apply();

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("index applied"));
        Mockito.verify(sourceIndexTuning).apply();
    }

    @Test
    public void restoreShouldRunIndexBeforeDatabaseSpecificStrategy() {
        DataSource dataSource = Mockito.mock(DataSource.class);
        DatabaseResolver resolver = Mockito.mock(DatabaseResolver.class);
        SourceDatabaseTuningStrategy strategy = Mockito.mock(SourceDatabaseTuningStrategy.class);
        DatabaseTuning sourceIndexTuning = Mockito.mock(DatabaseTuning.class);
        Mockito.when(resolver.resolve(dataSource)).thenReturn(DatabaseType.POSTGRESQL);
        Mockito.when(strategy.supports(DatabaseType.POSTGRESQL)).thenReturn(true);
        Mockito.when(strategy.restore(DatabaseDispatchEvent.CLEAN_DONE))
                .thenReturn(DatabaseTuningResult.success("configuration retained"));
        Mockito.when(sourceIndexTuning.restore(DatabaseDispatchEvent.CLEAN_DONE))
                .thenReturn(DatabaseTuningResult.success("index dropped"));

        DatabaseTuningResult result = new SourceDatabaseTuning(dataSource, resolver,
                Collections.singletonList(strategy), sourceIndexTuning)
                .restore(DatabaseDispatchEvent.CLEAN_DONE);

        Assert.assertTrue(result.isSuccess());
        Assert.assertTrue(result.getMessage().contains("index dropped"));
        org.mockito.InOrder order = Mockito.inOrder(sourceIndexTuning, strategy);
        order.verify(sourceIndexTuning).restore(DatabaseDispatchEvent.CLEAN_DONE);
        order.verify(strategy).restore(DatabaseDispatchEvent.CLEAN_DONE);
    }

    @Test
    public void applyShouldRunAllMatchingStrategiesAndRestoreInReverseOrder() {
        DataSource dataSource = Mockito.mock(DataSource.class);
        DatabaseResolver resolver = Mockito.mock(DatabaseResolver.class);
        SourceDatabaseTuningStrategy first = Mockito.mock(SourceDatabaseTuningStrategy.class);
        SourceDatabaseTuningStrategy second = Mockito.mock(SourceDatabaseTuningStrategy.class);
        Mockito.when(resolver.resolve(dataSource)).thenReturn(DatabaseType.POSTGRESQL);
        Mockito.when(first.supports(DatabaseType.POSTGRESQL)).thenReturn(true);
        Mockito.when(second.supports(DatabaseType.POSTGRESQL)).thenReturn(true);
        Mockito.when(first.apply()).thenReturn(DatabaseTuningResult.success("first applied"));
        Mockito.when(second.apply()).thenReturn(DatabaseTuningResult.success("second applied"));
        Mockito.when(first.restore(DatabaseDispatchEvent.CLEAN_DONE))
                .thenReturn(DatabaseTuningResult.success("first restored"));
        Mockito.when(second.restore(DatabaseDispatchEvent.CLEAN_DONE))
                .thenReturn(DatabaseTuningResult.success("second restored"));
        SourceDatabaseTuning tuning = new SourceDatabaseTuning(dataSource, resolver,
                Arrays.asList(first, second));

        DatabaseTuningResult applyResult = tuning.apply();
        DatabaseTuningResult restoreResult = tuning.restore(DatabaseDispatchEvent.CLEAN_DONE);

        Assert.assertEquals("first applied；second applied", applyResult.getMessage());
        Assert.assertEquals("second restored；first restored", restoreResult.getMessage());
        org.mockito.InOrder applyOrder = Mockito.inOrder(first, second);
        applyOrder.verify(first).apply();
        applyOrder.verify(second).apply();
        org.mockito.InOrder restoreOrder = Mockito.inOrder(second, first);
        restoreOrder.verify(second).restore(DatabaseDispatchEvent.CLEAN_DONE);
        restoreOrder.verify(first).restore(DatabaseDispatchEvent.CLEAN_DONE);
    }
}
