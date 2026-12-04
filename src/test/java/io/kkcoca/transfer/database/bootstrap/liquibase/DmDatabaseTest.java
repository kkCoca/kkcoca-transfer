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

/** 达梦 Liquibase Database 扩展单元测试。 */
public class DmDatabaseTest {

    @Test
    public void databaseFactoryShouldSelectDmImplementationAndUseUsernameAsSchema() throws Exception {
        DatabaseFactory.reset();
        DatabaseConnection connection = mock(DatabaseConnection.class);
        when(connection.getDatabaseProductName()).thenReturn("DM DBMS");
        when(connection.getDatabaseProductVersion()).thenReturn("8.1.3");
        when(connection.getDatabaseMajorVersion()).thenReturn(8);
        when(connection.getDatabaseMinorVersion()).thenReturn(1);
        when(connection.getURL()).thenReturn("jdbc:dm://localhost:5236");
        when(connection.getConnectionUserName()).thenReturn("transfer_dm_archive");

        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(connection);

        Assert.assertTrue(database instanceof DmDatabase);
        Assert.assertEquals("dm", database.getShortName());
        Assert.assertEquals("TRANSFER_DM_ARCHIVE", database.getDefaultSchemaName());
    }

    @Test
    public void shouldExposeDmDriverAndTypeMappings() {
        DmDatabase database = new DmDatabase();

        Assert.assertEquals("dm.jdbc.driver.DmDriver",
                database.getDefaultDriver("jdbc:dm://localhost:5236"));
        Assert.assertEquals("VARCHAR2(100)", database.renderColumnType(Types.VARCHAR, 100, null, null));
        Assert.assertEquals("NVARCHAR2(100)", database.renderColumnType(Types.NVARCHAR, 100, null, null));
        Assert.assertEquals("NUMBER(19,2)", database.renderColumnType(Types.DECIMAL, null, 19, 2));
        Assert.assertEquals("TIMESTAMP", database.renderColumnType(Types.TIMESTAMP, null, null, null));
        Assert.assertEquals("CLOB", database.renderColumnType(Types.CLOB, null, null, null));
        Assert.assertEquals("BLOB", database.renderColumnType(Types.BLOB, null, null, null));
    }

    @Test
    public void shouldAllowSupplementAndIndexLifecycleStatements() {
        DmDatabase database = new DmDatabase();

        Assert.assertTrue(database.supportsDdlStatement(new CreateTableStatement(null, null, "T_DM_LB")));
        Assert.assertTrue(database.supportsDdlStatement(new AddColumnStatement(
                null, null, "T_DM_LB", "NAME", "VARCHAR2(20)", null)));
        Assert.assertTrue(database.supportsDdlStatement(new CreateIndexStatement(
                "IDX_DM_LB_NAME", null, null, "T_DM_LB", false, null,
                new AddColumnConfig[]{column("NAME")})));
        Assert.assertTrue(database.supportsDdlStatement(
                new DropIndexStatement("IDX_DM_LB_NAME", null, null, "T_DM_LB", null)));
    }

    @Test
    public void coreGeneratorsShouldProduceDmCompatibleDdl() {
        DmDatabase database = new DmDatabase();
        database.setDefaultSchemaName("TRANSFER_DM_ARCHIVE");

        CreateTableStatement createTable = new CreateTableStatement(null, null, "DM_LB_PHASE1");
        LiquibaseDataType number = DataTypeFactory.getInstance().fromDescription("NUMBER(19)", database);
        LiquibaseDataType clob = DataTypeFactory.getInstance().fromDescription("CLOB", database);
        LiquibaseDataType blob = DataTypeFactory.getInstance().fromDescription("BLOB", database);
        createTable.addPrimaryKeyColumn("ID", number, null, null, null, new NotNullConstraint("ID"));
        createTable.addColumn("BODY", clob);
        createTable.addColumn("PAYLOAD", blob);

        String tableSql = singleSql(createTable, database).toLowerCase();
        String columnSql = singleSql(new AddColumnStatement(null, null, "DM_LB_PHASE1",
                "STATUS", "VARCHAR2(20)", "READY", new NotNullConstraint("STATUS")), database).toLowerCase();
        String normalIndexSql = singleSql(new CreateIndexStatement("IDX_DM_LB_STATUS", null, null,
                "DM_LB_PHASE1", false, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String uniqueIndexSql = singleSql(new CreateIndexStatement("UK_DM_LB_STATUS", null, null,
                "DM_LB_PHASE1", true, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String dropIndexSql = singleSql(new DropIndexStatement("IDX_DM_LB_STATUS", null, null,
                "DM_LB_PHASE1", null), database).toLowerCase();

        Assert.assertTrue(tableSql.startsWith("create table"));
        Assert.assertTrue(tableSql.contains("number(19)"));
        Assert.assertTrue(tableSql.contains("clob"));
        Assert.assertTrue(tableSql.contains("blob"));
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
