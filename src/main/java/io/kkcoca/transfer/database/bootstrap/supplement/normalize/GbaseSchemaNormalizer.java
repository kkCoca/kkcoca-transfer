package io.kkcoca.transfer.database.bootstrap.supplement.normalize;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalColumn;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.springframework.util.CollectionUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 南大通用数据库结构归一化实现。
 * <p>
 * 根据 PoC 验证结果，GBase JDBC metadata 在表、字段和索引读取上不稳定，因此通过系统表读取真实结构。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class GbaseSchemaNormalizer extends DefaultSchemaNormalizer {

    /**
     * 归一化指定业务表结构。
     *
     * @param dataSource 数据源
     * @param tableNames 业务表名列表
     * @param databaseType 数据库类型
     * @return 归一化结构
     */
    @Override
    public LogicalSchema normalize(DataSource dataSource, List<String> tableNames, DatabaseType databaseType) {
        if (Objects.isNull(dataSource)) {
            throw new IllegalStateException("数据源为空，无法归一化 GBase 数据库结构");
        }
        LogicalSchema schema = new LogicalSchema();
        if (CollectionUtils.isEmpty(tableNames)) {
            return schema;
        }
        try (Connection connection = dataSource.getConnection()) {
            for (String tableName : tableNames) {
                Integer tabId = readTabId(connection, tableName);
                if (Objects.isNull(tabId)) {
                    // 目标库缺表是可补齐差异，归一化阶段只表达“未发现”。
                    continue;
                }
                schema.addTable(readTable(connection, tableName, tabId));
            }
            return schema;
        } catch (SQLException e) {
            throw new IllegalStateException("读取 GBase 系统表失败，无法归一化数据库结构", e);
        }
    }

    /**
     * 读取 GBase 表 ID。
     *
     * @param connection 数据库连接
     * @param tableName 表名
     * @return 表 ID，不存在时返回 null
     * @throws SQLException 系统表读取失败时抛出
     */
    private Integer readTabId(Connection connection, String tableName) throws SQLException {
        String sql = "select tabid from systables where lower(tabname) = lower(?) and tabtype = 'T'";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tableName);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getInt(1) : null;
            }
        }
    }

    /**
     * 读取单表结构。
     *
     * @param connection 数据库连接
     * @param tableName 表名
     * @param tabId GBase 表 ID
     * @return 逻辑表结构
     * @throws SQLException 系统表读取失败时抛出
     */
    private LogicalTable readTable(Connection connection, String tableName, int tabId) throws SQLException {
        LogicalTable table = new LogicalTable(tableName);
        Map<Integer, String> columnMap = readColumnMap(connection, tabId);
        Set<String> primaryKeyIndexNames = readPrimaryKeyIndexNames(connection, tabId);
        List<String> primaryKeyColumns = readPrimaryKeyColumns(connection, tabId, columnMap, primaryKeyIndexNames);
        for (String primaryKeyColumn : primaryKeyColumns) {
            table.addPrimaryKeyColumn(primaryKeyColumn);
        }
        readColumns(connection, tabId, table);
        readIndexes(connection, tabId, table, columnMap, primaryKeyIndexNames, primaryKeyColumns);
        return table;
    }

    /**
     * 读取字段编号到字段名的映射。
     *
     * @param connection 数据库连接
     * @param tabId GBase 表 ID
     * @return 字段编号映射
     * @throws SQLException 系统表读取失败时抛出
     */
    private Map<Integer, String> readColumnMap(Connection connection, int tabId) throws SQLException {
        Map<Integer, String> columns = new LinkedHashMap<Integer, String>();
        String sql = "select colno, colname from syscolumns where tabid = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, tabId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    columns.put(resultSet.getInt("colno"), LogicalSchema.normalizeIdentifier(resultSet.getString("colname")));
                }
            }
        }
        return columns;
    }

    /**
     * 读取主键索引名。
     *
     * @param connection 数据库连接
     * @param tabId GBase 表 ID
     * @return 主键索引名集合
     * @throws SQLException 系统表读取失败时抛出
     */
    private Set<String> readPrimaryKeyIndexNames(Connection connection, int tabId) throws SQLException {
        Set<String> indexNames = new HashSet<String>();
        String sql = "select idxname from sysconstraints where tabid = ? and constrtype = 'P'";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, tabId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    indexNames.add(normalizeIndexName(resultSet.getString("idxname")));
                }
            }
        }
        return indexNames;
    }

    /**
     * 根据主键索引名读取主键字段。
     *
     * @param connection 数据库连接
     * @param tabId GBase 表 ID
     * @param columnMap 字段编号映射
     * @param primaryKeyIndexNames 主键索引名集合
     * @return 主键字段列表
     * @throws SQLException 系统表读取失败时抛出
     */
    private List<String> readPrimaryKeyColumns(Connection connection, int tabId, Map<Integer, String> columnMap,
            Set<String> primaryKeyIndexNames) throws SQLException {
        List<String> columns = new ArrayList<String>();
        if (primaryKeyIndexNames.isEmpty()) {
            return columns;
        }
        String sql = indexSql() + " where tabid = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, tabId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    if (primaryKeyIndexNames.contains(normalizeIndexName(resultSet.getString("idxname")))) {
                        columns.addAll(readIndexColumns(resultSet, columnMap));
                    }
                }
            }
        }
        return columns;
    }

    /**
     * 读取字段结构。
     *
     * @param connection 数据库连接
     * @param tabId GBase 表 ID
     * @param table 逻辑表结构
     * @throws SQLException 系统表读取失败时抛出
     */
    private void readColumns(Connection connection, int tabId, LogicalTable table) throws SQLException {
        Map<String, JdbcColumnMetadata> jdbcColumns = readJdbcColumnMetadata(connection, table.getPhysicalName());
        String sql = "select colno, colname, coltype from syscolumns where tabid = ? order by colno";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, tabId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    int colType = resultSet.getInt("coltype");
                    String columnName = LogicalSchema.normalizeIdentifier(resultSet.getString("colname"));
                    JdbcColumnMetadata jdbcColumn = jdbcColumns.get(columnName);
                    if (Objects.isNull(jdbcColumn)) {
                        throw new SQLException("GBase 查询结果缺少字段元数据：" + columnName);
                    }
                    boolean nullable = (colType & 256) == 0;
                    table.addColumn(new LogicalColumn(columnName, jdbcColumn.jdbcType,
                            portableTypeName(jdbcColumn.jdbcType, jdbcColumn.typeName),
                            jdbcColumn.length, jdbcColumn.precision, jdbcColumn.scale, nullable, null,
                            table.getPrimaryKeyColumns().contains(columnName), resultSet.getInt("colno")));
                }
            }
        }
    }

    /**
     * 读取普通索引和唯一索引。
     *
     * @param connection 数据库连接
     * @param tabId GBase 表 ID
     * @param table 逻辑表结构
     * @param columnMap 字段编号映射
     * @param primaryKeyIndexNames 主键索引名集合
     * @param primaryKeyColumns 主键字段列表
     * @throws SQLException 系统表读取失败时抛出
     */
    private void readIndexes(Connection connection, int tabId, LogicalTable table, Map<Integer, String> columnMap,
            Set<String> primaryKeyIndexNames, List<String> primaryKeyColumns) throws SQLException {
        String sql = indexSql() + " where tabid = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, tabId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String indexName = resultSet.getString("idxname");
                    List<String> indexColumns = readIndexColumns(resultSet, columnMap);
                    if (CollectionUtils.isEmpty(indexColumns)) {
                        continue;
                    }
                    boolean primaryKey = primaryKeyIndexNames.contains(normalizeIndexName(indexName))
                            || indexColumns.equals(primaryKeyColumns);
                    if (!primaryKey) {
                        // 主键约束由建表语句处理，补齐阶段不额外创建主键索引。
                        table.addIndex(new LogicalIndex(indexName, "U".equalsIgnoreCase(resultSet.getString("idxtype")),
                                indexColumns, false));
                    }
                }
            }
        }
    }

    /**
     * 读取 GBase 索引字段。
     *
     * @param resultSet 索引结果集
     * @param columnMap 字段编号映射
     * @return 索引字段列表
     * @throws SQLException 系统表读取失败时抛出
     */
    private List<String> readIndexColumns(ResultSet resultSet, Map<Integer, String> columnMap) throws SQLException {
        List<String> indexColumns = new ArrayList<String>();
        for (int i = 1; i <= 16; i++) {
            int part = resultSet.getInt("part" + i);
            if (part == 0) {
                break;
            }
            String columnName = columnMap.get(Math.abs(part));
            if (Objects.nonNull(columnName) && (indexColumns.isEmpty()
                    || !indexColumns.get(indexColumns.size() - 1).equals(columnName))) {
                indexColumns.add(columnName);
            }
        }
        return indexColumns;
    }

    /**
     * 获取 GBase 索引查询 SQL。
     *
     * @return 索引查询 SQL
     */
    private String indexSql() {
        return "select idxname, idxtype, part1, part2, part3, part4, part5, part6, part7, part8, "
                + "part9, part10, part11, part12, part13, part14, part15, part16 from sysindexes";
    }

    /** 使用零行查询读取 GBase 驱动返回的真实 JDBC 字段类型。 */
    private Map<String, JdbcColumnMetadata> readJdbcColumnMetadata(Connection connection, String tableName)
            throws SQLException {
        if (Objects.isNull(tableName) || !tableName.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new SQLException("GBase 表名非法：" + tableName);
        }
        Map<String, JdbcColumnMetadata> columns = new LinkedHashMap<String, JdbcColumnMetadata>();
        try (Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery("select * from " + tableName + " where 1=0")) {
            ResultSetMetaData metaData = resultSet.getMetaData();
            for (int index = 1; index <= metaData.getColumnCount(); index++) {
                String columnName = LogicalSchema.normalizeIdentifier(metaData.getColumnName(index));
                int jdbcType = metaData.getColumnType(index);
                columns.put(columnName, new JdbcColumnMetadata(jdbcType, metaData.getColumnTypeName(index),
                        isCharacterType(jdbcType) ? positive(metaData.getPrecision(index)) : null,
                        isNumericType(jdbcType) ? positive(metaData.getPrecision(index)) : null,
                        isNumericType(jdbcType) ? nonNegative(metaData.getScale(index)) : null));
            }
        }
        return columns;
    }

    /** 将驱动类型名收敛为跨数据库补齐可使用的通用类型名。 */
    private String portableTypeName(int jdbcType, String driverTypeName) {
        if (jdbcType == Types.TINYINT) {
            return "tinyint";
        }
        if (jdbcType == Types.SMALLINT) {
            return "smallint";
        }
        if (jdbcType == Types.INTEGER) {
            return "integer";
        }
        if (jdbcType == Types.BIGINT) {
            return "bigint";
        }
        if (jdbcType == Types.NUMERIC || jdbcType == Types.DECIMAL) {
            return "decimal";
        }
        if (jdbcType == Types.DATE) {
            return "date";
        }
        if (jdbcType == Types.TIMESTAMP || jdbcType == Types.TIMESTAMP_WITH_TIMEZONE) {
            return "timestamp";
        }
        if (jdbcType == Types.BLOB || jdbcType == Types.LONGVARBINARY) {
            return "blob";
        }
        if (jdbcType == Types.CLOB || jdbcType == Types.NCLOB || jdbcType == Types.LONGVARCHAR) {
            return "clob";
        }
        if (isCharacterType(jdbcType)) {
            return "varchar";
        }
        return driverTypeName;
    }
    /** 判断是否为具有长度属性的字符类型。 */
    private boolean isCharacterType(int jdbcType) {
        return jdbcType == Types.CHAR || jdbcType == Types.VARCHAR || jdbcType == Types.LONGVARCHAR
                || jdbcType == Types.NCHAR || jdbcType == Types.NVARCHAR
                || jdbcType == Types.LONGNVARCHAR;
    }

    /** 判断是否为具有精度属性的数值类型。 */
    private boolean isNumericType(int jdbcType) {
        return jdbcType == Types.TINYINT || jdbcType == Types.SMALLINT || jdbcType == Types.INTEGER
                || jdbcType == Types.BIGINT || jdbcType == Types.FLOAT || jdbcType == Types.REAL
                || jdbcType == Types.DOUBLE || jdbcType == Types.NUMERIC || jdbcType == Types.DECIMAL;
    }

    /** 正数转包装值，非正数表示驱动未提供。 */
    private Integer positive(int value) {
        return value > 0 ? Integer.valueOf(value) : null;
    }

    /** 非负数转包装值，负数表示驱动未提供。 */
    private Integer nonNegative(int value) {
        return value >= 0 ? Integer.valueOf(value) : null;
    }

    /** 单个 GBase 查询结果字段的 JDBC 类型信息。 */
    private static final class JdbcColumnMetadata {
        private final int jdbcType;
        private final String typeName;
        private final Integer length;
        private final Integer precision;
        private final Integer scale;

        private JdbcColumnMetadata(int jdbcType, String typeName, Integer length,
                Integer precision, Integer scale) {
            this.jdbcType = jdbcType;
            this.typeName = typeName;
            this.length = length;
            this.precision = precision;
            this.scale = scale;
        }

    }

    /**
     * 归一化索引名。
     *
     * @param indexName 索引名
     * @return 归一化索引名
     */
    private String normalizeIndexName(String indexName) {
        return Objects.isNull(indexName) ? "" : indexName.trim().toUpperCase(Locale.ENGLISH);
    }
}
