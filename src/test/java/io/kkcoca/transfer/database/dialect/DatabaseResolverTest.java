package io.kkcoca.transfer.database.dialect;

import org.junit.Assert;
import org.junit.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;

import static org.mockito.Mockito.*;

/**
 * 数据库类型解析器测试。
 *
 * @author by AI.Coding
 * @date 2026-06-11
 */
public class DatabaseResolverTest {

    private final DatabaseResolver resolver = new DatabaseResolver();

    @Test
    public void resolveJdbcUrlShouldSupportProductionDatabases() {
        Assert.assertEquals(DatabaseType.MYSQL, resolver.resolveJdbcUrl("jdbc:mysql://localhost:3306/test"));
        Assert.assertEquals(DatabaseType.ORACLE, resolver.resolveJdbcUrl("jdbc:oracle:thin:@localhost:1521:orcl"));
        Assert.assertEquals(DatabaseType.SQLSERVER, resolver.resolveJdbcUrl("jdbc:sqlserver://localhost:1433;DatabaseName=test"));
        Assert.assertEquals(DatabaseType.DM, resolver.resolveJdbcUrl("jdbc:dm://localhost:5236/test"));
        Assert.assertEquals(DatabaseType.KINGBASE, resolver.resolveJdbcUrl("jdbc:kingbase8://localhost:54321/test"));
        Assert.assertEquals(DatabaseType.POSTGRESQL, resolver.resolveJdbcUrl("jdbc:postgresql://localhost:5432/test"));
        Assert.assertEquals(DatabaseType.OSCAR, resolver.resolveJdbcUrl("jdbc:oscar://localhost:2003/test"));
        Assert.assertEquals(DatabaseType.GBASE, resolver.resolveJdbcUrl("jdbc:gbase://localhost:5258/test"));
        Assert.assertEquals(DatabaseType.GBASE, resolver.resolveJdbcUrl("jdbc:gbasedbt-sqli://localhost:9088/test"));
        Assert.assertEquals(DatabaseType.VASTBASE, resolver.resolveJdbcUrl("jdbc:vastbase://localhost:5432/test"));
    }

    @Test
    public void resolveProductNameShouldSupportProductionDatabases() {
        Assert.assertEquals(DatabaseType.MYSQL, resolver.resolveProductName("MySQL"));
        Assert.assertEquals(DatabaseType.ORACLE, resolver.resolveProductName("Oracle"));
        Assert.assertEquals(DatabaseType.SQLSERVER, resolver.resolveProductName("Microsoft SQL Server"));
        Assert.assertEquals(DatabaseType.DM, resolver.resolveProductName("DM DBMS"));
        Assert.assertEquals(DatabaseType.KINGBASE, resolver.resolveProductName("KingbaseES"));
        Assert.assertEquals(DatabaseType.POSTGRESQL, resolver.resolveProductName("PostgreSQL"));
        Assert.assertEquals(DatabaseType.OSCAR, resolver.resolveProductName("OSCAR"));
        Assert.assertEquals(DatabaseType.GBASE, resolver.resolveProductName("GBase 8a"));
        Assert.assertEquals(DatabaseType.VASTBASE, resolver.resolveProductName("Vastbase G100"));
        Assert.assertEquals(DatabaseType.VASTBASE, resolver.resolveProductName("HighGo Database"));
    }

    /**
     * 海量兼容 PostgreSQL 协议时，应优先根据产品名识别为海量。
     *
     * @throws Exception 模拟 JDBC 元数据失败时抛出
     */
    @Test
    public void resolveShouldPreferVastbaseProductNameWhenJdbcUrlUsesPostgresqlProtocol() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metaData = mock(DatabaseMetaData.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(metaData.getURL()).thenReturn("jdbc:postgresql://localhost:5432/test");
        when(metaData.getDatabaseProductName()).thenReturn("Vastbase");

        DatabaseType databaseType = resolver.resolve(dataSource);

        Assert.assertEquals(DatabaseType.VASTBASE, databaseType);
    }

    @Test
    public void resolveShouldPreferExplicitDataSourceTypeOverNormalizedMetadata() throws Exception {
        DataSource dataSource = mock(DataSource.class,
                withSettings().extraInterfaces(DatabaseTypeAwareDataSource.class));
        DatabaseTypeAwareDataSource typedDataSource = (DatabaseTypeAwareDataSource) dataSource;
        when(typedDataSource.getDatabaseType()).thenReturn(DatabaseType.VASTBASE);

        DatabaseType databaseType = resolver.resolve(dataSource);

        Assert.assertEquals(DatabaseType.VASTBASE, databaseType);
    }

    @Test
    public void resolveJdbcUrlShouldFailForUnknownDatabase() {
        try {
            resolver.resolveJdbcUrl("jdbc:unknown://localhost/test");
            Assert.fail("应抛出 UnsupportedDatabaseException");
        } catch (UnsupportedDatabaseException e) {
            Assert.assertTrue(e.getMessage().contains("不支持"));
        }
    }

    @Test
    public void resolveJdbcUrlShouldRecognizeSqliteForTestBootstrap() {
        Assert.assertEquals(DatabaseType.SQLITE, resolver.resolveJdbcUrl("jdbc:sqlite:target/test.db"));
    }
}
