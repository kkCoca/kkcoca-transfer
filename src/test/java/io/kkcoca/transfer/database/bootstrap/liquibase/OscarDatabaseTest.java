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

/** 神通 Oscar Liquibase Database 扩展单元测试。 */
public class OscarDatabaseTest {

    @Test
    public void databaseFactoryShouldSelectOscarImplementationAndUseUsernameAsSchema() throws Exception {
        DatabaseFactory.reset();
        DatabaseConnection connection = mock(DatabaseConnection.class);
        when(connection.getDatabaseProductName()).thenReturn("OSCAR");
        when(connection.getDatabaseProductVersion()).thenReturn("7.0.8");
        when(connection.getDatabaseMajorVersion()).thenReturn(7);
        when(connection.getDatabaseMinorVersion()).thenReturn(0);
        when(connection.getURL()).thenReturn("jdbc:oscar://localhost:2003/DTARCHIVE");
        when(connection.getConnectionUserName()).thenReturn("transfer_oscar_archive");

        Database database = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(connection);

        Assert.assertTrue(database instanceof OscarDatabase);
        Assert.assertEquals("oscar", database.getShortName());
        Assert.assertEquals("TRANSFER_OSCAR_ARCHIVE", database.getDefaultSchemaName());
    }

    @Test
    public void shouldExposeOscarDriverAndTypeMappings() {
        OscarDatabase database = new OscarDatabase();

        Assert.assertEquals("com.oscar.Driver",
                database.getDefaultDriver("jdbc:oscar://localhost:2003/DTARCHIVE"));
        Assert.assertEquals("VARCHAR2(100)", database.renderColumnType(Types.VARCHAR, 100, null, null));
        Assert.assertEquals("NVARCHAR2(100)", database.renderColumnType(Types.NVARCHAR, 100, null, null));
        Assert.assertEquals("NUMBER(19)", database.renderColumnType(Types.BIGINT, null, null, null));
        Assert.assertEquals("NUMBER(19,2)", database.renderColumnType(Types.DECIMAL, null, 19, 2));
        Assert.assertEquals("TIMESTAMP", database.renderColumnType(Types.TIMESTAMP, null, null, null));
        Assert.assertEquals("CLOB", database.renderColumnType(Types.CLOB, null, null, null));
        Assert.assertEquals("BLOB", database.renderColumnType(Types.BLOB, null, null, null));
    }

    @Test
    public void shouldAllowSupplementAndIndexLifecycleStatements() {
        OscarDatabase database = new OscarDatabase();

        Assert.assertTrue(database.supportsDdlStatement(new CreateTableStatement(null, null, "T_OSCAR_LB")));
        Assert.assertTrue(database.supportsDdlStatement(new AddColumnStatement(
                null, null, "T_OSCAR_LB", "NAME", "VARCHAR2(20)", null)));
        Assert.assertTrue(database.supportsDdlStatement(new CreateIndexStatement(
                "IDX_OSCAR_LB_NAME", null, null, "T_OSCAR_LB", false, null,
                new AddColumnConfig[]{column("NAME")})));
        Assert.assertTrue(database.supportsDdlStatement(
                new DropIndexStatement("IDX_OSCAR_LB_NAME", null, null, "T_OSCAR_LB", null)));
    }

    @Test
    public void coreGeneratorsShouldProduceOscarCompatibleDdl() {
        OscarDatabase database = new OscarDatabase();
        database.setDefaultSchemaName("TRANSFER_OSCAR_ARCHIVE");

        CreateTableStatement createTable = new CreateTableStatement(null, null, "OSCAR_LB_PHASE1");
        LiquibaseDataType number = DataTypeFactory.getInstance().fromDescription("NUMBER(19)", database);
        LiquibaseDataType clob = DataTypeFactory.getInstance().fromDescription("CLOB", database);
        LiquibaseDataType blob = DataTypeFactory.getInstance().fromDescription("BLOB", database);
        createTable.addPrimaryKeyColumn("ID", number, null, null, null, new NotNullConstraint("ID"));
        createTable.addColumn("BODY", clob);
        createTable.addColumn("PAYLOAD", blob);

        String tableSql = singleSql(createTable, database).toLowerCase();
        String columnSql = singleSql(new AddColumnStatement(null, null, "OSCAR_LB_PHASE1",
                "STATUS", "VARCHAR2(20)", "READY", new NotNullConstraint("STATUS")), database).toLowerCase();
        String normalIndexSql = singleSql(new CreateIndexStatement("IDX_OSCAR_LB_STATUS", null, null,
                "OSCAR_LB_PHASE1", false, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String uniqueIndexSql = singleSql(new CreateIndexStatement("UK_OSCAR_LB_STATUS", null, null,
                "OSCAR_LB_PHASE1", true, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String dropIndexSql = singleSql(new DropIndexStatement("IDX_OSCAR_LB_STATUS", null, null,
                "OSCAR_LB_PHASE1", null), database).toLowerCase();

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
