package io.kkcoca.transfer.stage.sync;

import io.kkcoca.transfer.database.dialect.DatabaseDialects;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import io.kkcoca.transfer.database.dialect.UnsupportedDatabaseException;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 同步表列名支撑能力，供 Reader 和 Writer 在包内复用数据库列发现逻辑。
 *
 * @author by AI.Coding
 * @date 2026-06-10
 */
public interface SyncTableColumnSupport {

    /**
     * 从数据库读取指定业务表的真实列名。
     *
     * @param dataSource 数据源
     * @param tableName 业务表名
     * @return 真实列名集合
     */
    default List<String> loadColumnNames(DataSource dataSource, String tableName) {
        return loadColumnMetadata(dataSource, tableName).getColumnNames();
    }
    /**
     * 从数据库读取指定业务表的 JDBC 列类型。
     *
     * @param dataSource 数据源
     * @param tableName 业务表名
     * @return 大写列名到 JDBC 类型的映射
     */
    default Map<String, Integer> loadColumnJdbcTypes(DataSource dataSource, String tableName) {
        return loadColumnMetadata(dataSource, tableName).getColumnJdbcTypes();
    }

    /**
     * 从数据库读取指定业务表的声明长度。
     *
     * @param dataSource 数据源
     * @param tableName 业务表名
     * @return 大写列名到声明长度的映射
     */
    default Map<String, Integer> loadColumnSizes(DataSource dataSource, String tableName) {
        return loadColumnMetadata(dataSource, tableName).getColumnSizes();
    }
    /**
     * 一次 JDBC metadata 扫描同时读取列名和列类型。
     *
     * @param dataSource 数据源
     * @param tableName 业务表名
     * @return 不可变的列元数据
     */
    default TableColumnMetadata loadColumnMetadata(DataSource dataSource, String tableName) {
        String normalizedTableName = normalizeIdentifier(tableName, "业务表名不能为空");
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            DatabaseType databaseType = resolveMetadataDatabaseType(metaData.getURL(), metaData.getDatabaseProductName());
            TableColumnMetadata metadata = databaseType == DatabaseType.GBASE
                    ? readQueryColumnMetadata(connection, normalizedTableName)
                    : readJdbcColumnMetadata(connection, metaData, databaseType, normalizedTableName);
            if (metadata.isEmpty()) {
                throw new IllegalArgumentException("业务表不存在或列元数据为空：" + normalizedTableName);
            }
            return metadata;
        } catch (SQLException e) {
            throw new IllegalStateException("读取业务表列元数据失败：" + normalizedTableName, e);
        }
    }

    /**
     * 按 JDBC URL 和产品名解析列元数据方言。
     *
     * <p>不能使用 productName.contains("gbase")，因为 KingbaseES 名称本身包含 gbase 子串。
     */
    default DatabaseType resolveMetadataDatabaseType(String jdbcUrl, String productName) {
        DatabaseResolver resolver = new DatabaseResolver();
        DatabaseType urlType = null;
        DatabaseType productType = null;
        if (StringUtils.hasText(jdbcUrl)) {
            try {
                urlType = resolver.resolveJdbcUrl(jdbcUrl);
            } catch (UnsupportedDatabaseException ignored) {
                // 继续使用产品名识别。
            }
        }
        if (StringUtils.hasText(productName)) {
            try {
                productType = resolver.resolveProductName(productName);
            } catch (UnsupportedDatabaseException ignored) {
                // URL 已识别时允许产品名未知。
            }
        }
        if (DatabaseType.VASTBASE == productType) {
            return productType;
        }
        if (urlType != null) {
            return urlType;
        }
        if (productType != null) {
            return productType;
        }
        throw new IllegalArgumentException("无法识别业务表列元数据数据库类型");
    }
    /** 从单个 metadata ResultSet 同时构造列名和列类型。 */
    default TableColumnMetadata readColumnMetadata(
            DatabaseMetaData metaData, String catalog, String schema, String tableName) throws SQLException {
        List<String> columns = new ArrayList<String>();
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        Map<String, Integer> columnSizes = new LinkedHashMap<String, Integer>();
        try (ResultSet resultSet = metaData.getColumns(catalog, schema, tableName, null)) {
            while (resultSet.next()) {
                String columnName = resultSet.getString("COLUMN_NAME");
                columns.add(columnName);
                if (Objects.nonNull(columnName)) {
                    String normalizedColumnName = columnName.trim().toUpperCase(Locale.ENGLISH);
                    columnTypes.put(normalizedColumnName, resultSet.getInt("DATA_TYPE"));
                    int columnSize = resultSet.getInt("COLUMN_SIZE");
                    if (columnSize > 0) {
                        columnSizes.put(normalizedColumnName, Integer.valueOf(columnSize));
                    }
                }
            }
        }
        return new TableColumnMetadata(columns, columnTypes, columnSizes);
    }

    /** 使用 JDBC DatabaseMetaData 读取普通数据库字段信息。 */
    default TableColumnMetadata readJdbcColumnMetadata(Connection connection, DatabaseMetaData metaData,
            DatabaseType databaseType, String tableName) throws SQLException {
        String catalog = connection.getCatalog();
        String schema = DatabaseDialects.getControlTableRuntimeDialect(databaseType)
                .getMetadataSchema(connection);
        for (String candidate : identifierCandidates(tableName)) {
            TableColumnMetadata metadata = readColumnMetadata(metaData, catalog, schema, candidate);
            if (!metadata.isEmpty()) {
                return metadata;
            }
        }
        return new TableColumnMetadata(Collections.emptyList(), Collections.emptyMap());
    }

    /**
     * 使用零行查询的 ResultSetMetaData 读取当前数据库真实字段类型。
     *
     * <p>GBase 的 DatabaseMetaData 可能跨数据库扫描，而查询结果元数据能够准确区分
     * 同名字段对应的 VARCHAR、CLOB 和 BLOB。</p>
     */
    default TableColumnMetadata readQueryColumnMetadata(Connection connection, String tableName) throws SQLException {
        String safeTableName = normalizeIdentifier(tableName, "业务表名不能为空");
        List<String> columns = new ArrayList<>();
        Map<String, Integer> columnTypes = new LinkedHashMap<>();
        Map<String, Integer> columnSizes = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery(
                        "select * from " + safeTableName + " where 1=0")) {
            ResultSetMetaData metaData = resultSet.getMetaData();
            for (int index = 1; index <= metaData.getColumnCount(); index++) {
                String columnName = metaData.getColumnName(index);
                String normalizedColumnName = columnName.trim().toUpperCase(Locale.ENGLISH);
                columns.add(columnName);
                columnTypes.put(normalizedColumnName, metaData.getColumnType(index));
                int columnSize = metaData.getPrecision(index);
                if (columnSize > 0) {
                    columnSizes.put(normalizedColumnName, Integer.valueOf(columnSize));
                }
            }
        }
        return new TableColumnMetadata(columns, columnTypes, columnSizes);
    }

    /** 获取大小写兼容的表名候选。 */
    default List<String> identifierCandidates(String identifier) {
        List<String> candidates = new ArrayList<String>();
        candidates.add(identifier);
        String lowerCase = identifier.toLowerCase(Locale.ENGLISH);
        if (!candidates.contains(lowerCase)) {
            candidates.add(lowerCase);
        }
        String upperCase = identifier.toUpperCase(Locale.ENGLISH);
        if (!candidates.contains(upperCase)) {
            candidates.add(upperCase);
        }
        return candidates;
    }
    /**
     * 校验并返回真实数据库列名。
     *
     * @param columns 真实列名集合
     * @param columnName 候选列名
     * @return 真实数据库列名
     */
    default String requireColumn(List<String> columns, String columnName) {
        if (CollectionUtils.isEmpty(columns)) {
            throw new IllegalArgumentException("业务表列清单不能为空");
        }
        String normalizedColumnName = normalizeIdentifier(columnName, "数据库列名不能为空");
        for (String column : columns) {
            if (Objects.nonNull(column) && normalizedColumnName.equals(column.trim().toUpperCase())) {
                return column;
            }
        }
        throw new IllegalArgumentException("业务表列不存在：" + columnName);
    }


    /**
     * 从 JDBC metadata 读取列名。
     *
     * @param metaData JDBC metadata
     * @param catalog catalog
     * @param schema schema
     * @param tableName 表名
     * @return 列名集合
     * @throws SQLException 读取失败时抛出
     */
    default List<String> readColumnNames(DatabaseMetaData metaData, String catalog, String schema, String tableName)
            throws SQLException {
        List<String> columns = new ArrayList<String>();
        try (ResultSet resultSet = metaData.getColumns(catalog, schema, tableName, null)) {
            while (resultSet.next()) {
                columns.add(resultSet.getString("COLUMN_NAME"));
            }
        }
        return columns;
    }

    /**
     * 从 JDBC metadata 读取列类型。
     *
     * @param metaData JDBC metadata
     * @param catalog catalog
     * @param schema schema
     * @param tableName 表名
     * @return 大写列名到 JDBC 类型的映射
     * @throws SQLException 读取失败时抛出
     */
    default Map<String, Integer> readColumnJdbcTypes(
            DatabaseMetaData metaData, String catalog, String schema, String tableName) throws SQLException {
        Map<String, Integer> columnTypes = new LinkedHashMap<String, Integer>();
        try (ResultSet resultSet = metaData.getColumns(catalog, schema, tableName, null)) {
            while (resultSet.next()) {
                String columnName = resultSet.getString("COLUMN_NAME");
                if (Objects.nonNull(columnName)) {
                    columnTypes.put(columnName.trim().toUpperCase(), resultSet.getInt("DATA_TYPE"));
                }
            }
        }
        return columnTypes;
    }

    /**
     * 归一化 SQL 标识符。
     *
     * @param identifier SQL 标识符
     * @param emptyMessage 空值错误信息
     * @return 大写 SQL 标识符
     */
    default String normalizeIdentifier(String identifier, String emptyMessage) {
        if (!StringUtils.hasText(identifier)) {
            throw new IllegalArgumentException(emptyMessage);
        }
        String trimmed = identifier.trim();
        if (!trimmed.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("SQL标识符非法：" + identifier);
        }
        return trimmed.toUpperCase();
    }

    /** 同一次 metadata 扫描得到的不可变列信息。 */
    final class TableColumnMetadata {
        private final List<String> columnNames;
        private final Map<String, Integer> columnJdbcTypes;
        private final Map<String, Integer> columnSizes;

        public TableColumnMetadata(List<String> columnNames, Map<String, Integer> columnJdbcTypes) {
            this(columnNames, columnJdbcTypes, Collections.<String, Integer>emptyMap());
        }

        public TableColumnMetadata(List<String> columnNames, Map<String, Integer> columnJdbcTypes,
                Map<String, Integer> columnSizes) {
            this.columnNames = Collections.unmodifiableList(new ArrayList<String>(columnNames));
            this.columnJdbcTypes = Collections.unmodifiableMap(
                    new LinkedHashMap<String, Integer>(columnJdbcTypes));
            this.columnSizes = Collections.unmodifiableMap(
                    new LinkedHashMap<String, Integer>(columnSizes));
        }

        public List<String> getColumnNames() {
            return columnNames;
        }

        public Map<String, Integer> getColumnJdbcTypes() {
            return columnJdbcTypes;
        }

        public Map<String, Integer> getColumnSizes() {
            return columnSizes;
        }

        private boolean isEmpty() {
            return columnNames.isEmpty();
        }
    }
}
