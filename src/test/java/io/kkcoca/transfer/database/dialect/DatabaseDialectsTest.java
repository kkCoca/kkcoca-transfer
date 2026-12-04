package io.kkcoca.transfer.database.dialect;

import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Arrays;

/**
 * 数据库方言注册表测试。
 *
 * @author by AI.Coding
 * @date 2026-06-11
 */
public class DatabaseDialectsTest {

    @Test
    public void getShouldReturnScriptsForProductionDatabases() {
        assertDialect(DatabaseType.MYSQL);
        assertDialect(DatabaseType.ORACLE);
        assertDialect(DatabaseType.SQLSERVER);
        assertDialect(DatabaseType.POSTGRESQL);
        assertDialect(DatabaseType.DM);
        assertDialect(DatabaseType.KINGBASE);
        assertDialect(DatabaseType.OSCAR);
        assertDialect(DatabaseType.GBASE);
        assertDialect(DatabaseType.VASTBASE, DatabaseType.POSTGRESQL);
    }

    @Test
    public void getShouldFailForNonProductionDialects() {
        assertUnsupported(DatabaseType.SQLITE);
    }

    @Test
    public void getControlTableRuntimeDialectShouldSupportSqliteForTestBootstrap() {
        DatabaseDialect dialect = DatabaseDialects.getControlTableRuntimeDialect(DatabaseType.SQLITE);
        Assert.assertEquals(DatabaseType.SQLITE, dialect.getType());
        Assert.assertTrue(new ClassPathResource(dialect.getControlScriptPath()).exists());
    }


    @Test
    public void indexControlShouldRejectUniqueOrEmptyIndex() {
        DatabaseDialect dialect = DatabaseDialects.get(DatabaseType.MYSQL);
        Assert.assertFalse(dialect.supportsIndexControl(true, Arrays.asList("A")));
        Assert.assertFalse(dialect.supportsIndexControl(false, java.util.Collections.<String>emptyList()));
        Assert.assertTrue(dialect.supportsIndexControl(false, Arrays.asList("A")));
    }

    @Test
    public void indexExistsSqlShouldBeGeneratedForAllProductionDialects() {
        for (DatabaseType databaseType : Arrays.asList(DatabaseType.MYSQL, DatabaseType.ORACLE,
                DatabaseType.SQLSERVER, DatabaseType.POSTGRESQL, DatabaseType.DM, DatabaseType.KINGBASE,
                DatabaseType.OSCAR, DatabaseType.GBASE, DatabaseType.VASTBASE)) {
            String sql = DatabaseDialects.get(databaseType).indexExistsSql("CTP_AFFAIR", "IDX_TEST");
            Assert.assertTrue(sql.contains("IDX_TEST"));
            Assert.assertTrue(sql.toUpperCase().contains("SELECT"));
        }
    }

    @Test
    public void gbaseIndexExistsSqlShouldUseCurrentDatabaseSystemTables() {
        String sql = DatabaseDialects.get(DatabaseType.GBASE)
                .indexExistsSql("CTP_AFFAIR", "IDX_TEST").toLowerCase();

        Assert.assertTrue(sql.contains("sysindexes"));
        Assert.assertTrue(sql.contains("systables"));
        Assert.assertFalse(sql.contains("information_schema"));
        Assert.assertFalse(sql.contains("database()"));
    }

    @Test
    public void kingbaseIndexExistsSqlShouldRestrictCurrentSchema() {
        String sql = DatabaseDialects.get(DatabaseType.KINGBASE)
                .indexExistsSql("CTP_AFFAIR", "IDX_TEST").toLowerCase();

        Assert.assertTrue(sql.contains("pg_indexes"));
        Assert.assertTrue(sql.contains("schemaname = current_schema()"));
    }

    @Test
    public void gbaseTableExistsShouldUseCurrentDatabaseSystemTable() throws Exception {
        Connection connection = Mockito.mock(Connection.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(connection.prepareStatement(Mockito.contains("systables"))).thenReturn(statement);
        Mockito.when(statement.executeQuery()).thenReturn(resultSet);
        Mockito.when(resultSet.next()).thenReturn(true);
        Mockito.when(resultSet.getInt(1)).thenReturn(1);

        boolean exists = DatabaseDialects.get(DatabaseType.GBASE)
                .tableExists(connection, "CTP_CONFIG");

        Assert.assertTrue(exists);
        Mockito.verify(statement).setString(1, "CTP_CONFIG");
        Mockito.verify(connection, Mockito.never()).getMetaData();
    }

    @Test
    public void gbaseIndexExistsShouldReuseDialectSql() throws Exception {
        Connection connection = Mockito.mock(Connection.class);
        PreparedStatement statement = Mockito.mock(PreparedStatement.class);
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(connection.prepareStatement(Mockito.contains("sysindexes"))).thenReturn(statement);
        Mockito.when(statement.executeQuery()).thenReturn(resultSet);
        Mockito.when(resultSet.next()).thenReturn(true);
        Mockito.when(resultSet.getInt(1)).thenReturn(1);

        boolean exists = DatabaseDialects.get(DatabaseType.GBASE)
                .indexExists(connection, "COL_SUMMARY", "IDX_COL_SUMMARY");

        Assert.assertTrue(exists);
        Mockito.verify(connection, Mockito.never()).getMetaData();
    }

    @Test
    public void kingbaseTableExistsShouldRestrictCurrentSchema() throws Exception {
        Connection connection = Mockito.mock(Connection.class);
        DatabaseMetaData metaData = Mockito.mock(DatabaseMetaData.class);
        ResultSet resultSet = Mockito.mock(ResultSet.class);
        Mockito.when(connection.getMetaData()).thenReturn(metaData);
        Mockito.when(connection.getSchema()).thenReturn("ctp_transfer_main");
        Mockito.when(metaData.getTables(Mockito.isNull(), Mockito.eq("ctp_transfer_main"),
                Mockito.eq("COL_SUMMARY"), Mockito.any(String[].class))).thenReturn(resultSet);
        Mockito.when(resultSet.next()).thenReturn(true);

        boolean exists = DatabaseDialects.get(DatabaseType.KINGBASE)
                .tableExists(connection, "COL_SUMMARY");

        Assert.assertTrue(exists);
    }
    @Test
    public void gbaseIndexLifecycleSqlShouldAvoidLiquibaseSchemaResolution() {
        DatabaseDialect dialect = DatabaseDialects.get(DatabaseType.GBASE);

        Assert.assertEquals("DROP INDEX IDX_TEST", dialect.dropIndexSql("CTP_AFFAIR", "IDX_TEST"));
        Assert.assertEquals("CREATE INDEX IDX_TEST ON CTP_AFFAIR(MEMBER_ID,CREATE_DATE)",
                dialect.createIndexSql("CTP_AFFAIR", "IDX_TEST", false,
                        Arrays.asList("MEMBER_ID", "CREATE_DATE")));
    }
    private void assertUnsupported(DatabaseType databaseType) {
        try {
            DatabaseDialects.get(databaseType);
            Assert.fail("应抛出 UnsupportedDatabaseException");
        } catch (UnsupportedDatabaseException e) {
            Assert.assertTrue(e.getMessage().contains("不支持"));
        }
    }

    private void assertDialect(DatabaseType databaseType) {
        assertDialect(databaseType, databaseType);
    }

    /**
     * 断言方言类型和脚本路径均可解析。
     *
     * @param databaseType 运行期数据库类型
     * @param scriptDatabaseType 脚本资源数据库类型
     */
    private void assertDialect(DatabaseType databaseType, DatabaseType scriptDatabaseType) {
        DatabaseDialect dialect = DatabaseDialects.get(databaseType);
        Assert.assertEquals(databaseType, dialect.getType());
        Assert.assertEquals("sql/control/" + scriptDatabaseType.name() + ".sql", dialect.getControlScriptPath());
        Assert.assertTrue(new ClassPathResource(dialect.getControlScriptPath()).exists());
    }
}
