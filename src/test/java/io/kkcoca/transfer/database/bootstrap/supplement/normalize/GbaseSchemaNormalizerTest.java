package io.kkcoca.transfer.database.bootstrap.supplement.normalize;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalColumn;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.junit.Assert;
import org.junit.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Types;
import java.util.Arrays;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * GBase 结构归一化器测试，验证系统表结构与查询结果 JDBC 类型的组合读取。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class GbaseSchemaNormalizerTest {

    private static final String TABLE_SQL =
            "select tabid from systables where lower(tabname) = lower(?) and tabtype = 'T'";
    private static final String COLUMN_MAP_SQL = "select colno, colname from syscolumns where tabid = ?";
    private static final String PRIMARY_KEY_SQL =
            "select idxname from sysconstraints where tabid = ? and constrtype = 'P'";
    private static final String COLUMN_SQL =
            "select colno, colname, coltype from syscolumns where tabid = ? order by colno";
    private static final String INDEX_SQL = "select idxname, idxtype, part1, part2, part3, part4, part5, part6, "
            + "part7, part8, part9, part10, part11, part12, part13, part14, part15, part16 "
            + "from sysindexes where tabid = ?";

    @Test
    public void normalizeShouldCombineSystemStructureAndResultSetTypes() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        mockTableLookup(connection, true);
        mockColumnMap(connection);
        mockPrimaryKeyLookup(connection);
        mockIndexQueries(connection);
        mockColumnRows(connection);
        mockResultMetadata(connection,
                new String[] {"ID", "SUBJECT", "AMOUNT"},
                new int[] {Types.BIGINT, Types.VARCHAR, Types.DECIMAL},
                new String[] {"bigint", "varchar", "decimal"},
                new int[] {19, 100, 18}, new int[] {0, 0, 2});
        GbaseSchemaNormalizer normalizer = new GbaseSchemaNormalizer();

        LogicalSchema schema = normalizer.normalize(
                dataSource, Arrays.asList("ORDER_HEADER"), DatabaseType.GBASE);

        LogicalTable table = schema.getTable("ORDER_HEADER");
        Assert.assertNotNull(table);
        Assert.assertEquals(Arrays.asList("ID"), table.getPrimaryKeyColumns());
        LogicalColumn id = table.getColumn("ID");
        Assert.assertEquals(Types.BIGINT, id.getLogicalType());
        Assert.assertEquals(Integer.valueOf(19), id.getPrecision());
        Assert.assertTrue(id.isPrimaryKey());
        Assert.assertFalse(id.isNullable());
        LogicalColumn subject = table.getColumn("SUBJECT");
        Assert.assertEquals(Types.VARCHAR, subject.getLogicalType());
        Assert.assertEquals(Integer.valueOf(100), subject.getLength());
        Assert.assertTrue(subject.isNullable());
        LogicalColumn amount = table.getColumn("AMOUNT");
        Assert.assertEquals(Types.DECIMAL, amount.getLogicalType());
        Assert.assertEquals(Integer.valueOf(18), amount.getPrecision());
        Assert.assertEquals(Integer.valueOf(2), amount.getScale());
        Assert.assertEquals(1, table.getIndexes().size());
        Assert.assertTrue(table.getIndexes().containsKey("N:SUBJECT"));
    }

    @Test
    public void normalizeShouldSkipMissingTable() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        mockTableLookup(connection, false);

        LogicalSchema schema = new GbaseSchemaNormalizer().normalize(
                dataSource, Arrays.asList("ORDER_HEADER"), DatabaseType.GBASE);

        Assert.assertNull(schema.getTable("ORDER_HEADER"));
    }

    @Test
    public void sameNamedContentColumnsShouldKeepActualClobAndVarcharTypes() throws Exception {
        LogicalColumn clob = normalizeSingleColumn("CONTENT", Types.CLOB, "clob", 72, 0);
        LogicalColumn varchar = normalizeSingleColumn("CONTENT", Types.VARCHAR, "varchar", 255, 0);

        Assert.assertEquals(Types.CLOB, clob.getLogicalType());
        Assert.assertNull(clob.getLength());
        Assert.assertEquals(Types.VARCHAR, varchar.getLogicalType());
        Assert.assertEquals(Integer.valueOf(255), varchar.getLength());
    }

    @Test
    public void lobTypeShouldComeFromResultSetMetadataInsteadOfColumnName() throws Exception {
        LogicalColumn blob = normalizeSingleColumn("CASEOBJECT", Types.BLOB, "blob", 72, 0);
        LogicalColumn clob = normalizeSingleColumn("ORDINARY_VALUE", Types.CLOB, "clob", 72, 0);

        Assert.assertEquals(Types.BLOB, blob.getLogicalType());
        Assert.assertEquals(Types.CLOB, clob.getLogicalType());
    }

    @Test
    public void timestampShouldKeepDriverReportedJdbcType() throws Exception {
        LogicalColumn column = normalizeSingleColumn(
                "CREATE_TIME", Types.TIMESTAMP, "datetime year to second", 19, 0);

        Assert.assertEquals(Types.TIMESTAMP, column.getLogicalType());
        Assert.assertEquals("timestamp", column.getOriginalTypeName());
    }

    private LogicalColumn normalizeSingleColumn(String columnName, int jdbcType,
            String typeName, int precision, int scale) throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        mockTableLookup(connection, true);
        mockSingleColumnMap(connection, columnName);
        mockEmptyResultSet(connection, PRIMARY_KEY_SQL);
        mockEmptyIndexQueries(connection);
        mockSingleColumnRows(connection, columnName);
        mockResultMetadata(connection, new String[] {columnName}, new int[] {jdbcType},
                new String[] {typeName}, new int[] {precision}, new int[] {scale});

        LogicalSchema schema = new GbaseSchemaNormalizer().normalize(
                dataSource, Arrays.asList("ORDER_HEADER"), DatabaseType.GBASE);
        return schema.getTable("ORDER_HEADER").getColumn(columnName);
    }

    private void mockTableLookup(Connection connection, boolean found) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.prepareStatement(TABLE_SQL)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(found, false);
        if (found) {
            when(resultSet.getInt(1)).thenReturn(101);
        }
    }

    private void mockColumnMap(Connection connection) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.prepareStatement(COLUMN_MAP_SQL)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true, true, true, false);
        when(resultSet.getInt("colno")).thenReturn(1, 2, 3);
        when(resultSet.getString("colname")).thenReturn("ID", "SUBJECT", "AMOUNT");
    }

    private void mockSingleColumnMap(Connection connection, String columnName) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.prepareStatement(COLUMN_MAP_SQL)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getInt("colno")).thenReturn(1);
        when(resultSet.getString("colname")).thenReturn(columnName);
    }

    private void mockPrimaryKeyLookup(Connection connection) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.prepareStatement(PRIMARY_KEY_SQL)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getString("idxname")).thenReturn("PK_ORDER_HEADER");
    }

    private void mockEmptyResultSet(Connection connection, String sql) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.prepareStatement(sql)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(false);
    }

    private void mockIndexQueries(Connection connection) throws Exception {
        PreparedStatement primaryStatement = mock(PreparedStatement.class);
        PreparedStatement indexStatement = mock(PreparedStatement.class);
        ResultSet primaryResultSet = mock(ResultSet.class);
        ResultSet indexResultSet = mock(ResultSet.class);
        when(connection.prepareStatement(INDEX_SQL)).thenReturn(primaryStatement, indexStatement);
        when(primaryStatement.executeQuery()).thenReturn(primaryResultSet);
        when(primaryResultSet.next()).thenReturn(true, true, false);
        when(primaryResultSet.getString("idxname")).thenReturn("PK_ORDER_HEADER", "IDX_ORDER_CODE");
        when(primaryResultSet.getInt("part1")).thenReturn(1);
        when(primaryResultSet.getInt("part2")).thenReturn(0);
        when(indexStatement.executeQuery()).thenReturn(indexResultSet);
        when(indexResultSet.next()).thenReturn(true, true, false);
        when(indexResultSet.getString("idxname")).thenReturn("PK_ORDER_HEADER", "IDX_ORDER_CODE");
        when(indexResultSet.getString("idxtype")).thenReturn("D");
        when(indexResultSet.getInt("part1")).thenReturn(1, 2);
        when(indexResultSet.getInt("part2")).thenReturn(0, 0);
    }

    private void mockEmptyIndexQueries(Connection connection) throws Exception {
        PreparedStatement primaryStatement = mock(PreparedStatement.class);
        PreparedStatement indexStatement = mock(PreparedStatement.class);
        ResultSet primaryResultSet = mock(ResultSet.class);
        ResultSet indexResultSet = mock(ResultSet.class);
        when(connection.prepareStatement(INDEX_SQL)).thenReturn(primaryStatement, indexStatement);
        when(primaryStatement.executeQuery()).thenReturn(primaryResultSet);
        when(primaryResultSet.next()).thenReturn(false);
        when(indexStatement.executeQuery()).thenReturn(indexResultSet);
        when(indexResultSet.next()).thenReturn(false);
    }

    private void mockColumnRows(Connection connection) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.prepareStatement(COLUMN_SQL)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true, true, true, false);
        when(resultSet.getString("colname")).thenReturn("ID", "SUBJECT", "AMOUNT");
        when(resultSet.getInt("colno")).thenReturn(1, 2, 3);
        when(resultSet.getInt("coltype")).thenReturn(258, 0, 5);
    }

    private void mockSingleColumnRows(Connection connection, String columnName) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(connection.prepareStatement(COLUMN_SQL)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true, false);
        when(resultSet.getString("colname")).thenReturn(columnName);
        when(resultSet.getInt("colno")).thenReturn(1);
        when(resultSet.getInt("coltype")).thenReturn(0);
    }

    private void mockResultMetadata(Connection connection, String[] columnNames,
            int[] jdbcTypes, String[] typeNames, int[] precisions, int[] scales) throws Exception {
        Statement statement = mock(Statement.class);
        ResultSet resultSet = mock(ResultSet.class);
        ResultSetMetaData metaData = mock(ResultSetMetaData.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("select * from ORDER_HEADER where 1=0")).thenReturn(resultSet);
        when(resultSet.getMetaData()).thenReturn(metaData);
        when(metaData.getColumnCount()).thenReturn(columnNames.length);
        for (int index = 0; index < columnNames.length; index++) {
            int jdbcIndex = index + 1;
            when(metaData.getColumnName(jdbcIndex)).thenReturn(columnNames[index]);
            when(metaData.getColumnType(jdbcIndex)).thenReturn(jdbcTypes[index]);
            when(metaData.getColumnTypeName(jdbcIndex)).thenReturn(typeNames[index]);
            when(metaData.getPrecision(jdbcIndex)).thenReturn(precisions[index]);
            when(metaData.getScale(jdbcIndex)).thenReturn(scales[index]);
        }
    }
}