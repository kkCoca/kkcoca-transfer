package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizer;
import io.kkcoca.transfer.database.dialect.DatabaseDialect;
import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.Arrays;
import java.util.Collections;

import static org.mockito.Mockito.mock;

/** 目标库索引调优DDL幂等性测试。 */
public class TargetDatabaseTuningDdlTest {

    private JdbcTemplate jdbcTemplate;
    private TargetDatabaseTuning tuning;
    private DatabaseDialect dialect;

    @Before
    public void setUp() {
        SingleConnectionDataSource dataSource =
                new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("CREATE TABLE ORDER_TASK (ID integer primary key, MEMBER_ID integer)");
        jdbcTemplate.execute("CREATE INDEX IDX_AFFAIR_MEMBER ON ORDER_TASK(MEMBER_ID)");
        tuning = new TargetDatabaseTuning(mock(IndexControlDao.class), dataSource, jdbcTemplate,
                mock(DatabaseResolver.class), mock(SchemaNormalizer.class), Collections.emptyList());
        dialect = DatabaseDialects.getControlTableRuntimeDialect(DatabaseType.SQLITE);
    }

    @Test
    public void dropIndexShouldUseDialectExistsSqlAndBeIdempotent() {
        IndexControl.IndexDefinition index = indexEntry();

        Assert.assertTrue(tuning.dropIndex(dialect, index));
        Assert.assertEquals(0, countIndex("IDX_AFFAIR_MEMBER"));
        Assert.assertTrue(tuning.dropIndex(dialect, index));
        Assert.assertEquals(0, countIndex("IDX_AFFAIR_MEMBER"));
    }

    @Test
    public void restoreIndexShouldUseDialectExistsSqlAndBeIdempotent() {
        IndexControl.IndexDefinition index = indexEntry();
        tuning.dropIndex(dialect, index);

        Assert.assertTrue(tuning.restoreIndex(dialect, index));
        Assert.assertEquals(1, countIndex("IDX_AFFAIR_MEMBER"));
        Assert.assertTrue(tuning.restoreIndex(dialect, index));
        Assert.assertEquals(1, countIndex("IDX_AFFAIR_MEMBER"));
    }

    private IndexControl.IndexDefinition indexEntry() {
        return new IndexControl.IndexDefinition("ORDER_TASK", "IDX_AFFAIR_MEMBER",
                false, Arrays.asList("MEMBER_ID"));
    }

    private int countIndex(String indexName) {
        Number count = jdbcTemplate.queryForObject(
                "SELECT COUNT(1) FROM sqlite_master WHERE type = 'index' AND name = ?",
                new Object[]{indexName}, Number.class);
        return count.intValue();
    }
}
