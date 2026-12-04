package io.kkcoca.transfer.database.bootstrap.liquibase;

import liquibase.change.AddColumnConfig;
import liquibase.database.Database;
import liquibase.database.DatabaseConnection;
import liquibase.database.DatabaseFactory;
import liquibase.datatype.DataTypeFactory;
import liquibase.datatype.LiquibaseDataType;
import liquibase.sql.Sql;
import liquibase.sqlgenerator.SqlGeneratorFactory;
import liquibase.statement.NotNullConstraint;
import liquibase.statement.core.AddColumnStatement;
import liquibase.statement.core.CreateIndexStatement;
import liquibase.statement.core.CreateTableStatement;
import liquibase.statement.core.DropIndexStatement;
import org.junit.Assert;
import org.junit.Test;

import java.sql.Types;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 人大金仓 Liquibase Database 扩展单元测试。 */
public class KingbaseDatabaseTest {

    @Test
    public void databaseFactoryShouldSelectKingbaseImplementation() throws Exception {
        DatabaseFactory.reset();
        DatabaseConnection connection = mock(DatabaseConnection.class);
        when(connection.getDatabaseProductName()).thenReturn("KingbaseES");
        when(connection.getDatabaseProductVersion()).thenReturn("V009R001C002B0014");
        when(connection.getDatabaseMajorVersion()).thenReturn(9);
        when(connection.getDatabaseMinorVersion()).thenReturn(1);
        when(connection.getURL()).thenReturn("jdbc:kingbase8://localhost:54321/transfer_test");
        when(connection.getConnectionUserName()).thenReturn("TRANSFER_KINGBASE_ARCHIVE");

        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(connection);

        Assert.assertTrue(database instanceof KingbaseDatabase);
        Assert.assertEquals("kingbase", database.getShortName());
    }

    @Test
    public void shouldExposeKingbaseDriverAndTypeMappings() {
        KingbaseDatabase database = new KingbaseDatabase();

        Assert.assertEquals("com.kingbase8.Driver",
                database.getDefaultDriver("jdbc:kingbase8://localhost:54321/transfer_test"));
        Assert.assertEquals("varchar(100)", database.renderColumnType(Types.VARCHAR, 100, null, null));
        Assert.assertEquals("numeric(19,2)", database.renderColumnType(Types.DECIMAL, null, 19, 2));
        Assert.assertEquals("timestamp", database.renderColumnType(Types.TIMESTAMP, null, null, null));
        Assert.assertEquals("text", database.renderColumnType(Types.CLOB, null, null, null));
        Assert.assertEquals("bytea", database.renderColumnType(Types.BLOB, null, null, null));
    }

    @Test
    public void shouldAllowSupplementAndIndexLifecycleStatements() {
        KingbaseDatabase database = new KingbaseDatabase();

        Assert.assertTrue(database.supportsDdlStatement(new CreateTableStatement(null, null, "T_KB_LB")));
        Assert.assertTrue(database.supportsDdlStatement(new AddColumnStatement(
                null, null, "T_KB_LB", "NAME", "varchar(20)", null)));
        Assert.assertTrue(database.supportsDdlStatement(new CreateIndexStatement(
                "IDX_KB_LB_NAME", null, null, "T_KB_LB", false, null,
                new AddColumnConfig[]{column("NAME")})));
        Assert.assertTrue(database.supportsDdlStatement(
                new DropIndexStatement("IDX_KB_LB_NAME", null, null, "T_KB_LB", null)));
    }

    @Test
    public void coreGeneratorsShouldProduceKingbaseCompatibleDdl() {
        KingbaseDatabase database = new KingbaseDatabase();
        database.setDefaultSchemaName("transfer_kingbase_archive");

        CreateTableStatement createTable = new CreateTableStatement(null, null, "KB_LB_PHASE1");
        LiquibaseDataType bigint = DataTypeFactory.getInstance().fromDescription("bigint", database);
        LiquibaseDataType text = DataTypeFactory.getInstance().fromDescription("text", database);
        LiquibaseDataType bytea = DataTypeFactory.getInstance().fromDescription("bytea", database);
        createTable.addPrimaryKeyColumn("ID", bigint, null, null, null, new NotNullConstraint("ID"));
        createTable.addColumn("BODY", text);
        createTable.addColumn("PAYLOAD", bytea);

        String tableSql = singleSql(createTable, database).toLowerCase();
        String columnSql = singleSql(new AddColumnStatement(null, null, "KB_LB_PHASE1",
                "STATUS", "varchar(20)", "READY", new NotNullConstraint("STATUS")), database).toLowerCase();
        String normalIndexSql = singleSql(new CreateIndexStatement("IDX_KB_LB_STATUS", null, null,
                "KB_LB_PHASE1", false, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String uniqueIndexSql = singleSql(new CreateIndexStatement("UK_KB_LB_STATUS", null, null,
                "KB_LB_PHASE1", true, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String dropIndexSql = singleSql(new DropIndexStatement("IDX_KB_LB_STATUS", null, null,
                "KB_LB_PHASE1", null), database).toLowerCase();

        Assert.assertTrue(tableSql.startsWith("create table"));
        Assert.assertTrue(tableSql.contains("bigint"));
        Assert.assertTrue(tableSql.contains("text"));
        Assert.assertTrue(tableSql.contains("bytea"));
        Assert.assertTrue(columnSql.startsWith("alter table"));
        Assert.assertTrue(columnSql.contains("default 'ready'"));
        Assert.assertTrue(columnSql.contains("not null"));
        Assert.assertTrue(normalIndexSql.startsWith("create index"));
        Assert.assertTrue(uniqueIndexSql.startsWith("create unique index"));
        Assert.assertTrue(dropIndexSql.startsWith("drop index"));
    }

    private static AddColumnConfig column(String name) {
        AddColumnConfig column = new AddColumnConfig();
        column.setName(name);
        return column;
    }

    private static String singleSql(liquibase.statement.SqlStatement statement, Database database) {
        Sql[] sqls = SqlGeneratorFactory.getInstance().generateSql(statement, database);
        Assert.assertEquals(1, sqls.length);
        return sqls[0].toSql();
    }
}
