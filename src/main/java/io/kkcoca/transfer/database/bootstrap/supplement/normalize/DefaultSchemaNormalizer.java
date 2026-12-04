package io.kkcoca.transfer.database.bootstrap.supplement.normalize;

import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalColumn;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import org.springframework.util.CollectionUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 基于 JDBC metadata 的通用结构归一化实现。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class DefaultSchemaNormalizer implements SchemaNormalizer {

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
            throw new IllegalStateException("数据源为空，无法归一化数据库结构");
        }
        LogicalSchema schema = new LogicalSchema();
        if (CollectionUtils.isEmpty(tableNames)) {
            return schema;
        }
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            for (String tableName : tableNames) {
                TableLocation tableLocation = findTable(metaData, connection, tableName, databaseType);
                if (Objects.isNull(tableLocation)) {
                    // 目标库缺表是可补齐差异，归一化阶段只表达“未发现”。
                    continue;
                }
                schema.addTable(readTable(connection, metaData, tableName, tableLocation, databaseType));
            }
            return schema;
        } catch (SQLException e) {
            throw new IllegalStateException("读取数据库元数据失败，无法归一化数据库结构", e);
        }
    }

    /**
     * 查找真实表位置。
     *
     * @param metaData 数据库元数据
     * @param connection 数据库连接
     * @param expectedTableName 期望表名
     * @return 表位置，不存在时返回 null
     * @throws SQLException 元数据读取失败时抛出
     */
    private TableLocation findTable(DatabaseMetaData metaData, Connection connection, String expectedTableName,
            DatabaseType databaseType) throws SQLException {
        String catalog = connection.getCatalog();
        String schemaPattern = metadataSchema(connection, databaseType);
        TableLocation exact = findTableByPattern(metaData, catalog, schemaPattern,
                expectedTableName, expectedTableName, false);
        if (Objects.nonNull(exact)) {
            return exact;
        }
        TableLocation upper = findTableByPattern(metaData, catalog, schemaPattern,
                LogicalSchema.normalizeIdentifier(expectedTableName), expectedTableName, false);
        if (Objects.nonNull(upper)) {
            return upper;
        }
        // MySQL 必须先限定当前 catalog，避免把服务器上其他测试库的同名表误判为当前库歧义。
        TableLocation currentCatalogMatch = findTableByPattern(metaData, catalog, schemaPattern,
                "%", expectedTableName, true);
        if (Objects.nonNull(currentCatalogMatch) || Objects.isNull(catalog)) {
            return currentCatalogMatch;
        }
        // 部分国产库 catalog 返回不稳定，仅在当前 catalog 未命中时执行跨 catalog 兜底扫描。
        return findTableByPattern(metaData, null, schemaPattern, "%", expectedTableName, true, catalog);
    }


    /** 金仓和 Oscar JDBC 在 schema 为空时会返回整个实例的同名表，必须限定当前连接 Schema。 */
    private String metadataSchema(Connection connection, DatabaseType databaseType) throws SQLException {
        if (DatabaseType.KINGBASE != databaseType && DatabaseType.OSCAR != databaseType) {
            return null;
        }
        String schema = DatabaseType.KINGBASE == databaseType ? connection.getSchema() : null;
        if (schema == null || schema.trim().isEmpty()) {
            schema = connection.getMetaData().getUserName();
        }
        if (schema == null) {
            return null;
        }
        return DatabaseType.KINGBASE == databaseType
                ? schema.trim().toLowerCase(java.util.Locale.ENGLISH)
                : schema.trim().toUpperCase(java.util.Locale.ENGLISH);
    }
    /**
     * 按 pattern 查找表。
     *
     * @param metaData 数据库元数据
     * @param catalog catalog
     * @param schemaPattern schema pattern
     * @param tableNamePattern 表名 pattern
     * @param expectedTableName 期望表名
     * @param allowUniqueCaseInsensitive 是否允许唯一的非精确大小写匹配
     * @return 表位置，不存在时返回 null
     * @throws SQLException 元数据读取失败时抛出
     */
    private TableLocation findTableByPattern(DatabaseMetaData metaData, String catalog, String schemaPattern,
            String tableNamePattern, String expectedTableName, boolean allowUniqueCaseInsensitive)
            throws SQLException {
        return findTableByPattern(metaData, catalog, schemaPattern, tableNamePattern,
                expectedTableName, allowUniqueCaseInsensitive, null);
    }

    /**
     * 按 pattern 查找表，并在 JDBC catalog 参数失效时按元数据返回值回选当前 catalog。
     *
     * @param metaData 数据库元数据
     * @param catalog catalog 查询条件
     * @param schemaPattern schema pattern
     * @param tableNamePattern 表名 pattern
     * @param expectedTableName 期望表名
     * @param allowUniqueCaseInsensitive 是否允许唯一的非精确大小写匹配
     * @param preferredCatalog 全局扫描后优先选择的当前 catalog
     * @return 表位置，不存在时返回 null
     * @throws SQLException 元数据读取失败时抛出
     */
    private TableLocation findTableByPattern(DatabaseMetaData metaData, String catalog, String schemaPattern,
            String tableNamePattern, String expectedTableName, boolean allowUniqueCaseInsensitive,
            String preferredCatalog) throws SQLException {
        List<TableLocation> matches = new ArrayList<TableLocation>();
        try (ResultSet tables = metaData.getTables(catalog, schemaPattern, tableNamePattern, new String[]{"TABLE"})) {
            while (tables.next()) {
                String actualName = tables.getString("TABLE_NAME");
                if (LogicalSchema.normalizeIdentifier(actualName)
                        .equals(LogicalSchema.normalizeIdentifier(expectedTableName))) {
                    addTableLocation(matches, new TableLocation(tables.getString("TABLE_CAT"),
                            tables.getString("TABLE_SCHEM"), actualName));
                }
            }
        }
        List<TableLocation> preferredMatches = matchesInCatalog(matches, preferredCatalog);
        if (!preferredMatches.isEmpty()) {
            // MySQL 驱动可能忽略 getTables 的 catalog 参数，全局结果必须回选当前连接 catalog。
            return selectTableLocation(preferredMatches, expectedTableName, allowUniqueCaseInsensitive);
        }
        if (Objects.nonNull(preferredCatalog)) {
            // 当前 catalog 未命中同名表时，绝不借用其他业务库结构（避免读错库），按“缺表”返回未命中。
            // 缺表是可补齐差异，由结构补齐阶段决定是否建表，而不是启动/激活期硬失败。
            return null;
        }
        return selectTableLocation(matches, expectedTableName, allowUniqueCaseInsensitive);
    }

    /**
     * 筛选元数据中属于指定 catalog 的候选表。
     *
     * @param matches 全部候选表
     * @param preferredCatalog 当前连接 catalog
     * @return 当前 catalog 下的候选表
     */
    private List<TableLocation> matchesInCatalog(List<TableLocation> matches, String preferredCatalog) {
        List<TableLocation> preferred = new ArrayList<TableLocation>();
        if (Objects.isNull(preferredCatalog)) {
            return preferred;
        }
        for (TableLocation match : matches) {
            if (preferredCatalog.equalsIgnoreCase(match.getCatalog())) {
                preferred.add(match);
            }
        }
        return preferred;
    }

    /**
     * 添加去重后的表位置，兼容部分 JDBC 驱动重复返回同一元数据记录。
     *
     * @param matches 已收集候选表
     * @param candidate 新候选表
     */
    private void addTableLocation(List<TableLocation> matches, TableLocation candidate) {
        for (TableLocation match : matches) {
            if (Objects.equals(match.getCatalog(), candidate.getCatalog())
                    && Objects.equals(match.getSchema(), candidate.getSchema())
                    && Objects.equals(match.getTableName(), candidate.getTableName())) {
                return;
            }
        }
        matches.add(candidate);
    }

    /**
     * 从忽略大小写命中的候选中选择唯一物理表，优先采用与业务名称完全一致的表。
     *
     * @param matches 元数据候选表
     * @param expectedTableName 业务期望表名
     * @param allowUniqueCaseInsensitive 是否允许唯一的非精确大小写匹配
     * @return 唯一表位置，无候选时返回 null
     * @throws SQLException 非精确候选不唯一时抛出
     */
    private TableLocation selectTableLocation(List<TableLocation> matches, String expectedTableName,
            boolean allowUniqueCaseInsensitive) throws SQLException {
        if (CollectionUtils.isEmpty(matches)) {
            return null;
        }
        for (TableLocation match : matches) {
            if (Objects.equals(expectedTableName, match.getTableName())) {
                // 大小写敏感库可能同时存在同名变体，业务名称精确命中时应稳定选择精确表。
                return match;
            }
        }
        if (matches.size() == 1 && allowUniqueCaseInsensitive) {
            return matches.get(0);
        }
        if (matches.size() == 1) {
            // 快速查询只负责精确命中，非精确候选必须经最终扫描确认没有大小写变体。
            return null;
        }
        throw new SQLException("表名匹配不唯一：expected=" + expectedTableName
                + ", candidates=" + tableNames(matches));
    }

    /**
     * 汇总候选物理表名用于异常诊断。
     *
     * @param matches 元数据候选表
     * @return 候选表名列表
     */
    private List<String> tableNames(List<TableLocation> matches) {
        List<String> names = new ArrayList<String>(matches.size());
        for (TableLocation match : matches) {
            names.add("catalog=" + match.getCatalog() + ",schema=" + match.getSchema()
                    + ",table=" + match.getTableName());
        }
        return names;
    }

    /**
     * 读取单表完整结构。
     *
     * @param connection 数据库连接
     * @param metaData 数据库元数据
     * @param logicalTableName 业务逻辑表名
     * @param tableLocation 表位置
     * @param databaseType 数据库类型
     * @return 逻辑表结构
     * @throws SQLException 元数据读取失败时抛出
     */
    private LogicalTable readTable(Connection connection, DatabaseMetaData metaData, String logicalTableName,
            TableLocation tableLocation, DatabaseType databaseType) throws SQLException {
        LogicalTable table = new LogicalTable(logicalTableName, tableLocation.getTableName());
        readPrimaryKeys(metaData, tableLocation, table);
        readColumns(metaData, tableLocation, table);
        List<List<String>> foreignKeyColumnSets = readForeignKeyColumnSets(metaData, tableLocation);
        Set<String> unsupportedIndexNames = readUnsupportedIndexNames(connection, databaseType, tableLocation.getTableName());
        readIndexes(connection, metaData, tableLocation, table, foreignKeyColumnSets,
                unsupportedIndexNames, databaseType);
        return table;
    }

    /**
     * 读取主键字段。
     *
     * @param metaData 数据库元数据
     * @param tableLocation 表位置
     * @param table 逻辑表结构
     * @throws SQLException 元数据读取失败时抛出
     */
    private void readPrimaryKeys(DatabaseMetaData metaData, TableLocation tableLocation, LogicalTable table)
            throws SQLException {
        List<PrimaryKeyColumn> columns = new ArrayList<PrimaryKeyColumn>();
        try (ResultSet primaryKeys = metaData.getPrimaryKeys(tableLocation.getCatalog(), tableLocation.getSchema(),
                tableLocation.getTableName())) {
            while (primaryKeys.next()) {
                columns.add(new PrimaryKeyColumn(primaryKeys.getString("COLUMN_NAME"), primaryKeys.getShort("KEY_SEQ")));
            }
        }
        Collections.sort(columns, Comparator.comparingInt(PrimaryKeyColumn::getKeySeq));
        for (PrimaryKeyColumn column : columns) {
            table.addPrimaryKeyColumn(column.getColumnName());
        }
    }

    /**
     * 读取字段结构。
     *
     * @param metaData 数据库元数据
     * @param tableLocation 表位置
     * @param table 逻辑表结构
     * @throws SQLException 元数据读取失败时抛出
     */
    private void readColumns(DatabaseMetaData metaData, TableLocation tableLocation, LogicalTable table)
            throws SQLException {
        try (ResultSet columns = metaData.getColumns(tableLocation.getCatalog(), tableLocation.getSchema(),
                tableLocation.getTableName(), null)) {
            while (columns.next()) {
                String columnName = columns.getString("COLUMN_NAME");
                boolean primaryKey = table.getPrimaryKeyColumns().contains(LogicalSchema.normalizeIdentifier(columnName));
                LogicalColumn column = new LogicalColumn(columnName, columns.getInt("DATA_TYPE"),
                        columns.getString("TYPE_NAME"), columns.getInt("COLUMN_SIZE"), columns.getInt("COLUMN_SIZE"),
                        columns.getInt("DECIMAL_DIGITS"),
                        columns.getInt("NULLABLE") == DatabaseMetaData.columnNullable,
                        columns.getString("COLUMN_DEF"), primaryKey, columns.getInt("ORDINAL_POSITION"));
                table.addColumn(column);
            }
        }
    }

    /**
     * 读取外键字段集合。
     *
     * @param metaData 数据库元数据
     * @param tableLocation 表位置
     * @return 外键字段集合
     * @throws SQLException 元数据读取失败时抛出
     */
    private List<List<String>> readForeignKeyColumnSets(DatabaseMetaData metaData, TableLocation tableLocation) throws SQLException {
        Map<String, Map<Short, String>> foreignKeys = new LinkedHashMap<String, Map<Short, String>>();
        try (ResultSet importedKeys = metaData.getImportedKeys(tableLocation.getCatalog(), tableLocation.getSchema(),
                tableLocation.getTableName())) {
            while (importedKeys.next()) {
                String fkName = importedKeys.getString("FK_NAME");
                String columnName = importedKeys.getString("FKCOLUMN_NAME");
                short sequence = importedKeys.getShort("KEY_SEQ");
                if (Objects.isNull(columnName)) {
                    continue;
                }
                String key = Objects.isNull(fkName) ? columnName : fkName;
                Map<Short, String> columns = foreignKeys.get(key);
                if (Objects.isNull(columns)) {
                    columns = new LinkedHashMap<Short, String>();
                    foreignKeys.put(key, columns);
                }
                columns.put(sequence, LogicalSchema.normalizeIdentifier(columnName));
            }
        }
        return toOrderedColumnSets(foreignKeys);
    }

    /**
     * 转换外键字段顺序。
     *
     * @param foreignKeys 外键字段映射
     * @return 有序字段集合
     */
    private List<List<String>> toOrderedColumnSets(Map<String, Map<Short, String>> foreignKeys) {
        List<List<String>> result = new ArrayList<List<String>>();
        for (Map<Short, String> columns : foreignKeys.values()) {
            List<Map.Entry<Short, String>> ordered = new ArrayList<Map.Entry<Short, String>>(columns.entrySet());
            ordered.sort(Comparator.comparing(Map.Entry::getKey));
            List<String> columnSet = new ArrayList<String>(ordered.size());
            for (Map.Entry<Short, String> entry : ordered) {
                columnSet.add(entry.getValue());
            }
            result.add(columnSet);
        }
        return result;
    }

    /**
     * 读取当前阶段不支持自动治理的特殊索引名。
     *
     * @param connection 数据库连接
     * @param databaseType 数据库类型
     * @param tableName 表名
     * @return 不支持的索引名集合
     * @throws SQLException 元数据读取失败时抛出
     */
    private Set<String> readUnsupportedIndexNames(Connection connection, DatabaseType databaseType, String tableName) throws SQLException {
        Set<String> indexNames = new LinkedHashSet<String>();
        switch (databaseType) {
            case MYSQL:
            case GBASE:
                addUnsupportedIndexNames(connection, indexNames,
                        "SELECT DISTINCT INDEX_NAME FROM information_schema.statistics "
                                + "WHERE table_schema = database() AND table_name = ? "
                                + "AND upper(INDEX_TYPE) NOT IN ('BTREE')",
                        tableName);
                break;
            case ORACLE:
            case DM:
            case OSCAR:
                addUnsupportedIndexNames(connection, indexNames,
                        "SELECT INDEX_NAME FROM user_indexes WHERE table_name = upper(?) "
                                + "AND upper(INDEX_TYPE) NOT IN ('NORMAL', 'NORMAL/REV')",
                        tableName);
                break;
            case POSTGRESQL:
            case KINGBASE:
            case VASTBASE:
                addUnsupportedIndexNames(connection, indexNames,
                        "SELECT indexname FROM pg_indexes WHERE lower(tablename) = lower(?) "
                                + "AND lower(indexdef) NOT LIKE '% using btree %'",
                        tableName);
                break;
            case SQLSERVER:
                addUnsupportedIndexNames(connection, indexNames,
                        "SELECT i.name FROM sys.indexes i JOIN sys.objects o ON i.object_id = o.object_id "
                                + "WHERE o.name = ? AND (i.type_desc <> 'NONCLUSTERED' OR i.has_filter = 1)",
                        tableName);
                break;
            default:
                break;
        }
        return indexNames;
    }

    /**
     * 执行特殊索引查询并追加索引名。
     *
     * @param connection 数据库连接
     * @param indexNames 索引名集合
     * @param sql 查询 SQL
     * @param tableName 表名
     * @throws SQLException 查询失败时抛出
     */
    private void addUnsupportedIndexNames(Connection connection, Set<String> indexNames, String sql, String tableName) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tableName);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    String indexName = resultSet.getString(1);
                    if (Objects.nonNull(indexName)) {
                        indexNames.add(LogicalSchema.normalizeIdentifier(indexName));
                    }
                }
            }
        }
    }

    /**
     * 读取索引结构。
     *
     * @param metaData 数据库元数据
     * @param tableLocation 表位置
     * @param table 逻辑表结构
     * @param foreignKeyColumnSets 外键字段集合
     * @param unsupportedIndexNames 不支持的索引名集合
     * @throws SQLException 元数据读取失败时抛出
     */
    private void readIndexes(Connection connection, DatabaseMetaData metaData, TableLocation tableLocation,
            LogicalTable table, List<List<String>> foreignKeyColumnSets,
            Set<String> unsupportedIndexNames, DatabaseType databaseType) throws SQLException {
        Map<String, IndexBuilder> builders = new LinkedHashMap<String, IndexBuilder>();
        if (DatabaseType.OSCAR == databaseType) {
            readOscarIndexes(connection, tableLocation.getTableName(), builders, unsupportedIndexNames);
            addIndexes(table, foreignKeyColumnSets, builders);
            return;
        }
        // Oracle 精确元数据模式会收集全表统计信息；索引规范化操作不会消耗这些统计信息。
        boolean approximate = DatabaseType.ORACLE == databaseType;
        try (ResultSet indexes = metaData.getIndexInfo(tableLocation.getCatalog(), tableLocation.getSchema(),
                tableLocation.getTableName(), false, approximate)) {
            while (indexes.next()) {
                if (indexes.getShort("TYPE") == DatabaseMetaData.tableIndexStatistic) {
                    continue;
                }
                String indexName = indexes.getString("INDEX_NAME");
                String columnName = indexes.getString("COLUMN_NAME");
                if (!org.springframework.util.StringUtils.hasText(indexName)
                        || !org.springframework.util.StringUtils.hasText(columnName)) {
                    continue;
                }
                String normalizedIndexName = LogicalSchema.normalizeIdentifier(indexName);
                if (unsupportedIndexNames.contains(normalizedIndexName)) {
                    continue;
                }
                IndexBuilder builder = builders.get(normalizedIndexName);
                if (Objects.isNull(builder)) {
                    builder = new IndexBuilder(indexName, !indexes.getBoolean("NON_UNIQUE"));
                    builders.put(normalizedIndexName, builder);
                }
                builder.addColumn(columnName, indexes.getShort("ORDINAL_POSITION"));
            }
        }
        addIndexes(table, foreignKeyColumnSets, builders);
    }

    private void readOscarIndexes(Connection connection, String tableName,
            Map<String, IndexBuilder> builders, Set<String> unsupportedIndexNames) throws SQLException {
        String sql = "select c.INDEX_NAME,c.COLUMN_NAME,c.COLUMN_POSITION,i.UNIQUENESS "
                + "from USER_IND_COLUMNS c,USER_INDEXES i "
                + "where c.INDEX_NAME=i.INDEX_NAME and c.TABLE_NAME=i.TABLE_NAME "
                + "and c.TABLE_NAME=? order by c.INDEX_NAME,c.COLUMN_POSITION";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, LogicalSchema.normalizeIdentifier(tableName));
            try (ResultSet indexes = statement.executeQuery()) {
                while (indexes.next()) {
                    String indexName = indexes.getString("INDEX_NAME");
                    String columnName = indexes.getString("COLUMN_NAME");
                    if (!org.springframework.util.StringUtils.hasText(indexName)
                            || !org.springframework.util.StringUtils.hasText(columnName)) {
                        continue;
                    }
                    String normalizedIndexName = LogicalSchema.normalizeIdentifier(indexName);
                    if (unsupportedIndexNames.contains(normalizedIndexName)) {
                        continue;
                    }
                    IndexBuilder builder = builders.get(normalizedIndexName);
                    if (Objects.isNull(builder)) {
                        boolean unique = "UNIQUE".equalsIgnoreCase(indexes.getString("UNIQUENESS"));
                        builder = new IndexBuilder(indexName, unique);
                        builders.put(normalizedIndexName, builder);
                    }
                    builder.addColumn(columnName, indexes.getShort("COLUMN_POSITION"));
                }
            }
        }
    }

    private void addIndexes(LogicalTable table, List<List<String>> foreignKeyColumnSets,
            Map<String, IndexBuilder> builders) {
        for (IndexBuilder builder : builders.values()) {
            LogicalIndex index = builder.build(table.getPrimaryKeyColumns(), foreignKeyColumnSets);
            if (!index.isPrimaryKey()) {
                // 主键约束由建表语句处理，补齐阶段不额外创建主键索引。
                table.addIndex(index);
            }
        }
    }

    /**
     * 判断字段列表是否以指定前缀开始。
     *
     * @param columns 索引字段
     * @param prefix 外键字段前缀
     * @return true 表示命中前缀
     */
    private static boolean startsWith(List<String> columns, List<String> prefix) {
        if (columns.size() < prefix.size()) {
            return false;
        }
        for (int i = 0; i < prefix.size(); i++) {
            if (!Objects.equals(columns.get(i), prefix.get(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 单表位置描述。
     *
     * @author by AI.Coding
     * @date 2026-06-18
     */
    private static final class TableLocation {

        /** catalog 名称。 */
        private final String catalog;

        /** schema 名称。 */
        private final String schema;

        /** 真实表名。 */
        private final String tableName;

        /**
         * 创建单表位置描述。
         *
         * @param catalog catalog 名称
         * @param schema schema 名称
         * @param tableName 真实表名
         */
        private TableLocation(String catalog, String schema, String tableName) {
            this.catalog = catalog;
            this.schema = schema;
            this.tableName = tableName;
        }

        /**
         * 获取 catalog 名称。
         *
         * @return catalog 名称
         */
        private String getCatalog() {
            return catalog;
        }

        /**
         * 获取 schema 名称。
         *
         * @return schema 名称
         */
        private String getSchema() {
            return schema;
        }

        /**
         * 获取真实表名。
         *
         * @return 真实表名
         */
        private String getTableName() {
            return tableName;
        }
    }

    /**
     * 主键字段临时结构。
     *
     * @author by AI.Coding
     * @date 2026-06-18
     */
    private static final class PrimaryKeyColumn {

        /** 字段名。 */
        private final String columnName;

        /** 主键字段顺序。 */
        private final int keySeq;

        /**
         * 创建主键字段临时结构。
         *
         * @param columnName 字段名
         * @param keySeq 主键字段顺序
         */
        private PrimaryKeyColumn(String columnName, int keySeq) {
            this.columnName = columnName;
            this.keySeq = keySeq;
        }

        /**
         * 获取字段名。
         *
         * @return 字段名
         */
        private String getColumnName() {
            return columnName;
        }

        /**
         * 获取主键字段顺序。
         *
         * @return 主键字段顺序
         */
        private int getKeySeq() {
            return keySeq;
        }
    }

    /**
     * 索引读取临时构造器。
     *
     * @author by AI.Coding
     * @date 2026-06-18
     */
    private static final class IndexBuilder {

        /** 索引名。 */
        private final String name;

        /** 是否唯一索引。 */
        private final boolean unique;

        /** 顺序到字段名的映射。 */
        private final Map<Short, String> columns = new LinkedHashMap<Short, String>();

        /**
         * 创建索引构造器。
         *
         * @param name 索引名
         * @param unique 是否唯一索引
         */
        private IndexBuilder(String name, boolean unique) {
            this.name = name;
            this.unique = unique;
        }

        /**
         * 添加索引字段。
         *
         * @param columnName 字段名
         * @param ordinalPosition 字段顺序
         */
        private void addColumn(String columnName, short ordinalPosition) {
            columns.put(ordinalPosition, columnName);
        }

        /**
         * 构造逻辑索引。
         *
         * @param primaryKeyColumns 主键字段列表
         * @param foreignKeyColumnSets 外键字段集合
         * @return 逻辑索引
         */
        private LogicalIndex build(List<String> primaryKeyColumns, List<List<String>> foreignKeyColumnSets) {
            List<String> orderedColumns = orderedColumns();
            Set<String> normalizedIndexColumns = new LinkedHashSet<String>(orderedColumns);
            boolean primaryKey = !CollectionUtils.isEmpty(primaryKeyColumns)
                    && normalizedIndexColumns.equals(new LinkedHashSet<String>(primaryKeyColumns));
            boolean foreignKeySupporting = isForeignKeySupportingIndex(orderedColumns, foreignKeyColumnSets);
            return new LogicalIndex(name, unique, orderedColumns, primaryKey, foreignKeySupporting);
        }

        /**
         * 获取按字段顺序排列的索引字段。
         *
         * @return 归一化后的索引字段
         */
        private List<String> orderedColumns() {
            List<String> orderedColumns = new ArrayList<String>();
            List<Short> positions = new ArrayList<Short>(columns.keySet());
            Collections.sort(positions);
            for (Short position : positions) {
                orderedColumns.add(LogicalSchema.normalizeIdentifier(columns.get(position)));
            }
            return orderedColumns;
        }

        /**
         * 判断索引是否支撑外键约束。
         *
         * @param columns 索引字段
         * @param foreignKeyColumnSets 外键字段集合
         * @return true 表示索引字段前缀命中外键字段
         */
        private boolean isForeignKeySupportingIndex(List<String> columns, List<List<String>> foreignKeyColumnSets) {
            if (CollectionUtils.isEmpty(foreignKeyColumnSets)) {
                return false;
            }
            for (List<String> foreignKeyColumns : foreignKeyColumnSets) {
                if (startsWith(columns, foreignKeyColumns)) {
                    return true;
                }
            }
            return false;
        }
    }
}
