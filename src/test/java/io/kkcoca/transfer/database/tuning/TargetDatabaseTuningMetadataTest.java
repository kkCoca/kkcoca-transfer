package io.kkcoca.transfer.database.tuning;

import io.kkcoca.transfer.control.dao.IndexControlDao;
import io.kkcoca.transfer.control.entity.IndexControl;
import io.kkcoca.transfer.control.exception.ControlException;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.DefaultSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.GbaseSchemaNormalizer;
import io.kkcoca.transfer.database.bootstrap.supplement.normalize.SchemaNormalizerAdapter;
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
import java.util.List;

import static org.mockito.Mockito.mock;

/** 目标库索引调优metadata识别测试。 */
public class TargetDatabaseTuningMetadataTest {

    private TargetDatabaseTuning tuning;

    @Before
    public void setUp() {
        SingleConnectionDataSource dataSource =
                new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("PRAGMA foreign_keys = ON");
        jdbcTemplate.execute("CREATE TABLE ORDER_TASK (ID integer primary key, MEMBER_ID integer, CREATE_DATE integer, OBJECT_ID integer)");
        jdbcTemplate.execute("CREATE INDEX IDX_AFFAIR_MEMBER_DATE ON ORDER_TASK(MEMBER_ID, CREATE_DATE)");
        jdbcTemplate.execute("CREATE UNIQUE INDEX UQ_AFFAIR_OBJECT ON ORDER_TASK(OBJECT_ID)");
        jdbcTemplate.execute("CREATE INDEX IDX_AFFAIR_EXPR ON ORDER_TASK(abs(MEMBER_ID))");
        jdbcTemplate.execute("CREATE TABLE ORDER_PARENT (ID integer primary key)");
        jdbcTemplate.execute("CREATE TABLE ORDER_CHILD (ID integer primary key, PARENT_ID integer, "
                + "FOREIGN KEY(PARENT_ID) REFERENCES ORDER_PARENT(ID))");
        jdbcTemplate.execute("CREATE INDEX IDX_CHILD_PARENT ON ORDER_CHILD(PARENT_ID)");
        tuning = new TargetDatabaseTuning(mock(IndexControlDao.class), dataSource, jdbcTemplate,
                mock(DatabaseResolver.class), createSchemaNormalizerAdapter(), Collections.emptyList());
    }

    @Test
    public void readControllableIndexesShouldFilterUniqueSpecialAndForeignKeyIndexes() {
        List<IndexControl.IndexDefinition> indexes = tuning.readControllableIndexes(
                Arrays.asList("ORDER_TASK", "ORDER_CHILD"),
                DatabaseDialects.getControlTableRuntimeDialect(DatabaseType.SQLITE));

        Assert.assertEquals(1, indexes.size());
        Assert.assertEquals("IDX_AFFAIR_MEMBER_DATE", indexes.get(0).getIndexName());
        Assert.assertFalse(indexes.get(0).isUnique());
        Assert.assertEquals(Arrays.asList("MEMBER_ID", "CREATE_DATE"), indexes.get(0).getColumns());
    }

    @Test(expected = ControlException.class)
    public void readControllableIndexesShouldFailWhenUnsupportedIndexCatalogQueryFails() {
        tuning.readControllableIndexes(Arrays.asList("ORDER_TASK"),
                DatabaseDialects.get(DatabaseType.MYSQL));
    }

    private SchemaNormalizerAdapter createSchemaNormalizerAdapter() {
        SchemaNormalizerAdapter adapter = new SchemaNormalizerAdapter();
        adapter.setDefaultNormalizer(new DefaultSchemaNormalizer());
        adapter.register(DatabaseType.GBASE, new GbaseSchemaNormalizer());
        return adapter;
    }
}
