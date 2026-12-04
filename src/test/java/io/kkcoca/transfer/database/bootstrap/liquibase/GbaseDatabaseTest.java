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

/** 南大通用 GBase Liquibase Database 扩展单元测试。 */
public class GbaseDatabaseTest {

    @Test
    public void databaseFactoryShouldRegisterGbaseImplementation() throws Exception {
        DatabaseFactory.reset();
        DatabaseConnection connection = mock(DatabaseConnection.class);
        when(connection.getDatabaseProductName()).thenReturn("GBase 8s Server");

        DatabaseFactory factory = DatabaseFactory.getInstance();
        Assert.assertTrue(factory.getImplementedDatabases().toString(),
                factory.getImplementedDatabases().stream().anyMatch(GbaseDatabase.class::isInstance));
        Database database = factory.getImplementedDatabases().stream()
                .filter(GbaseDatabase.class::isInstance).findFirst().orElse(null);
        Assert.assertNotNull(database);
        Assert.assertTrue(database.isCorrectDatabaseImplementation(connection));
        Assert.assertEquals("gbase", database.getShortName());
    }

    @Test
    public void shouldExposeGbaseDriverAndTypeMappings() throws Exception {
        GbaseDatabase database = new GbaseDatabase();

        DatabaseConnection kingbaseConnection = mock(DatabaseConnection.class);
        when(kingbaseConnection.getDatabaseProductName()).thenReturn("KingbaseES");
        Assert.assertFalse(database.isCorrectDatabaseImplementation(kingbaseConnection));
        Assert.assertEquals("com.gbasedbt.jdbc.Driver", database.getDefaultDriver(
                "jdbc:gbasedbt-sqli://localhost:9088/dtarchive:GBASEDBTSERVER=transfer_test"));
        Assert.assertEquals("VARCHAR(100)", database.renderColumnType(Types.VARCHAR, 100, null, null));
        Assert.assertEquals("BIGINT", database.renderColumnType(Types.BIGINT, null, null, null));
        Assert.assertEquals("DECIMAL(19,2)", database.renderColumnType(Types.DECIMAL, null, 19, 2));
        Assert.assertEquals("TIMESTAMP", database.renderColumnType(Types.TIMESTAMP, null, null, null));
        Assert.assertEquals("CLOB", database.renderColumnType(Types.CLOB, null, null, null));
        Assert.assertEquals("BLOB", database.renderColumnType(Types.BLOB, null, null, null));
    }

    @Test
    public void shouldAllowSupplementAndIndexLifecycleStatements() {
        GbaseDatabase database = new GbaseDatabase();

        Assert.assertTrue(database.supportsDdlStatement(new CreateTableStatement(null, null, "T_GBASE_LB")));
        Assert.assertTrue(database.supportsDdlStatement(new AddColumnStatement(
                null, null, "T_GBASE_LB", "NAME", "VARCHAR(20)", null)));
        Assert.assertTrue(database.supportsDdlStatement(new CreateIndexStatement(
                "IDX_GBASE_LB_NAME", null, null, "T_GBASE_LB", false, null,
                new AddColumnConfig[]{column("NAME")})));
        Assert.assertTrue(database.supportsDdlStatement(
                new DropIndexStatement("IDX_GBASE_LB_NAME", null, null, "T_GBASE_LB", null)));
    }

    @Test
    public void coreGeneratorsShouldProduceGbaseCompatibleDdl() {
        GbaseDatabase database = new GbaseDatabase();
        database.setDefaultSchemaName("transfer_gbase_archive");

        CreateTableStatement createTable = new CreateTableStatement(null, null, "GBASE_LB_PHASE1");
        LiquibaseDataType bigint = DataTypeFactory.getInstance().fromDescription("BIGINT", database);
        LiquibaseDataType clob = DataTypeFactory.getInstance().fromDescription("CLOB", database);
        LiquibaseDataType blob = DataTypeFactory.getInstance().fromDescription("BLOB", database);
        createTable.addPrimaryKeyColumn("ID", bigint, null, null, null, new NotNullConstraint("ID"));
        createTable.addColumn("BODY", clob);
        createTable.addColumn("PAYLOAD", blob);

        String tableSql = singleSql(createTable, database).toLowerCase();
        String columnSql = singleSql(new AddColumnStatement(null, null, "GBASE_LB_PHASE1",
                "STATUS", "VARCHAR(20)", "READY", new NotNullConstraint("STATUS")), database).toLowerCase();
        String normalIndexSql = singleSql(new CreateIndexStatement("IDX_GBASE_LB_STATUS", null, null,
                "GBASE_LB_PHASE1", false, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String uniqueIndexSql = singleSql(new CreateIndexStatement("UK_GBASE_LB_STATUS", null, null,
                "GBASE_LB_PHASE1", true, null, new AddColumnConfig[]{column("STATUS")}), database).toLowerCase();
        String dropIndexSql = singleSql(new DropIndexStatement("IDX_GBASE_LB_STATUS", null, null,
                "GBASE_LB_PHASE1", null), database).toLowerCase();

        Assert.assertTrue(tableSql.startsWith("create table"));
        Assert.assertTrue(tableSql, tableSql.contains("bigint") || tableSql.contains("int8"));
        Assert.assertTrue(tableSql.contains("clob"));
        Assert.assertTrue(tableSql.contains("blob"));
        Assert.assertTrue(tableSql.contains("primary key"));
        Assert.assertTrue(columnSql.startsWith("alter table"));
        Assert.assertTrue(columnSql.contains("default 'ready'"));
        Assert.assertTrue(columnSql.contains("not null"));
        Assert.assertTrue(normalIndexSql.startsWith("create index"));
        Assert.assertTrue(uniqueIndexSql.startsWith("create unique index"));
        Assert.assertTrue(dropIndexSql.startsWith("drop index"));
        Assert.assertFalse("GBase当前库DDL不得生成空catalog冒号限定符", tableSql.contains(":"));
        Assert.assertFalse("GBase当前库索引DDL不得生成空catalog冒号限定符", normalIndexSql.contains(":"));
        Assert.assertFalse("GBase当前库唯一索引DDL不得生成空catalog冒号限定符", uniqueIndexSql.contains(":"));
        Assert.assertFalse("GBase当前库删索引DDL不得生成空catalog冒号限定符", dropIndexSql.contains(":"));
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
