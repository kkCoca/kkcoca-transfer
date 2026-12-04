package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.database.bootstrap.supplement.execute.LiquibaseSchemaDifferenceApplier;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 国产数据库目标库索引调优DDL测试。 */
public class TargetDatabaseTuningDomesticDatabaseTest {

    @Test public void dmShouldUseLiquibaseForIndexTuning() { assertUsesLiquibaseIndexDdl(DatabaseType.DM); }
    @Test public void kingbaseShouldUseLiquibaseForIndexTuning() { assertUsesLiquibaseIndexDdl(DatabaseType.KINGBASE); }
    @Test public void oscarShouldUseLiquibaseForIndexTuning() { assertUsesLiquibaseIndexDdl(DatabaseType.OSCAR); }
    @Test public void gbaseShouldUseLiquibaseForIndexTuning() { assertUsesLiquibaseIndexDdl(DatabaseType.GBASE); }

    @Test
    public void gbaseRestoreShouldAcceptEquivalentColumnIndex() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        DataSource dataSource = mock(DataSource.class);
        LiquibaseSchemaDifferenceApplier schemaApplier = mock(LiquibaseSchemaDifferenceApplier.class);
        when(jdbcTemplate.queryForObject(anyString(), eq(Number.class))).thenReturn(0);
        when(schemaApplier.generateCreateIndexDdl(eq(dataSource), eq(DatabaseType.GBASE),
                eq("ORDER_STATUS_HISTORY"), any(LogicalIndex.class)))
                .thenReturn(Collections.singletonList(
                        "CREATE INDEX IDX_OLD ON ORDER_STATUS_HISTORY(PROCESS_ID)"));
        SQLException sqlException = new SQLException("列（或一组列）中已经存在索引。", "S0011", -350);
        doThrow(new UncategorizedSQLException("create", "CREATE INDEX", sqlException))
                .when(jdbcTemplate).execute(anyString());
        TargetDatabaseTuning tuning = tuning(dataSource, jdbcTemplate, schemaApplier);
        IndexControl.IndexDefinition index = new IndexControl.IndexDefinition(
                "ORDER_STATUS_HISTORY", "IDX_OLD", false, Arrays.asList("PROCESS_ID"));

        Assert.assertTrue(tuning.restoreIndex(DatabaseDialects.get(DatabaseType.GBASE), index));
    }

    private void assertUsesLiquibaseIndexDdl(DatabaseType databaseType) {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        DataSource dataSource = mock(DataSource.class);
        LiquibaseSchemaDifferenceApplier schemaApplier = mock(LiquibaseSchemaDifferenceApplier.class);
        when(jdbcTemplate.queryForObject(anyString(), eq(Number.class))).thenReturn(1, 0);
        when(schemaApplier.generateDropIndexDdl(eq(dataSource), eq(databaseType),
                eq("ORDER_TASK"), eq("IDX_AFFAIR_MEMBER")))
                .thenReturn(Collections.singletonList("DROP INDEX IDX_AFFAIR_MEMBER"));
        when(schemaApplier.generateCreateIndexDdl(eq(dataSource), eq(databaseType),
                eq("ORDER_TASK"), any(LogicalIndex.class)))
                .thenReturn(Collections.singletonList(
                        "CREATE INDEX IDX_AFFAIR_MEMBER ON ORDER_TASK(MEMBER_ID)"));
        TargetDatabaseTuning tuning = tuning(dataSource, jdbcTemplate, schemaApplier);
        DatabaseDialect dialect = DatabaseDialects.get(databaseType);
        IndexControl.IndexDefinition index = new IndexControl.IndexDefinition(
                "ORDER_TASK", "IDX_AFFAIR_MEMBER", false, Arrays.asList("MEMBER_ID"));

        Assert.assertTrue(tuning.dropIndex(dialect, index));
        Assert.assertTrue(tuning.restoreIndex(dialect, index));

        verify(schemaApplier).generateDropIndexDdl(
                dataSource, databaseType, "ORDER_TASK", "IDX_AFFAIR_MEMBER");
        verify(schemaApplier).generateCreateIndexDdl(
                eq(dataSource), eq(databaseType), eq("ORDER_TASK"), any(LogicalIndex.class));
        verify(jdbcTemplate).execute("DROP INDEX IDX_AFFAIR_MEMBER");
        verify(jdbcTemplate).execute("CREATE INDEX IDX_AFFAIR_MEMBER ON ORDER_TASK(MEMBER_ID)");
    }

    private TargetDatabaseTuning tuning(DataSource dataSource, JdbcTemplate jdbcTemplate,
            LiquibaseSchemaDifferenceApplier schemaApplier) {
        return new TargetDatabaseTuning(mock(IndexControlDao.class), dataSource, jdbcTemplate,
                mock(DatabaseResolver.class), mock(SchemaNormalizer.class), schemaApplier,
                Collections.emptyList());
    }
}
