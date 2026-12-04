package io.kkcoca.transfer.stage.sync.insertifabsent;

import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;

/** 不存在时写入策略注册表测试。 */
public class InsertIfAbsentDialectsTest {

    @Test
    public void sqliteShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.SQLITE)
                instanceof SqliteInsertIfAbsentDialect);
    }

    @Test
    public void unknownDatabaseShouldUseDefaultDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(null)
                instanceof DefaultInsertIfAbsentDialect);
    }

    @Test
    public void postgresqlShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.POSTGRESQL)
                instanceof PostgresqlInsertIfAbsentDialect);
    }

    @Test
    public void kingbaseShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.KINGBASE)
                instanceof KingbaseInsertIfAbsentDialect);
    }

    @Test
    public void vastbaseShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.VASTBASE)
                instanceof VastbaseInsertIfAbsentDialect);
    }

    @Test
    public void mysqlShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.MYSQL)
                instanceof MysqlInsertIfAbsentDialect);
    }

    @Test
    public void oracleShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.ORACLE)
                instanceof OracleInsertIfAbsentDialect);
    }

    @Test
    public void dmShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.DM)
                instanceof DmInsertIfAbsentDialect);
    }

    @Test
    public void sqlServerShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.SQLSERVER)
                instanceof SqlServerInsertIfAbsentDialect);
    }

    @Test
    public void gbaseShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.GBASE)
                instanceof GbaseInsertIfAbsentDialect);
    }

    @Test
    public void oscarShouldUseNativeDialect() {
        Assert.assertTrue(InsertIfAbsentDialects.get(DatabaseType.OSCAR)
                instanceof OscarInsertIfAbsentDialect);
    }
}
