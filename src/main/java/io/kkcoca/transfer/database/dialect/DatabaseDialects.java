package io.kkcoca.transfer.database.dialect;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 数据库方言注册表。
 *
 * @author by AI.Coding
 * @date 2026-06-11
 */
public final class DatabaseDialects {

    /** DDL 标识符白名单，索引名和表名只能来自数据库 metadata。 */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_$#]*");

    private static final Map<DatabaseType, DatabaseDialect> DIALECTS;

    static {
        Map<DatabaseType, DatabaseDialect> dialects = new EnumMap<>(DatabaseType.class);
        register(dialects, DatabaseType.MYSQL);
        register(dialects, DatabaseType.ORACLE);
        register(dialects, DatabaseType.SQLSERVER);
        register(dialects, DatabaseType.POSTGRESQL);
        register(dialects, DatabaseType.DM);
        register(dialects, DatabaseType.KINGBASE);
        register(dialects, DatabaseType.OSCAR);
        register(dialects, DatabaseType.GBASE);
        register(dialects, DatabaseType.VASTBASE, DatabaseType.POSTGRESQL);
        DIALECTS = Collections.unmodifiableMap(dialects);
    }

    private DatabaseDialects() {
    }

    /**
     * 获取生产数据库方言。
     *
     * @param databaseType 数据库类型
     * @return 数据库方言
     */
    public static DatabaseDialect get(DatabaseType databaseType) {
        DatabaseDialect dialect = DIALECTS.get(databaseType);
        if (java.util.Objects.isNull(dialect)) {
            throw new UnsupportedDatabaseException("不支持的数据库方言: " + databaseType);
        }
        return dialect;
    }

    /**
     * 获取控制表运行期方言。
     *
     * @param databaseType 数据库类型
     * @return 控制表运行期方言
     */
    public static DatabaseDialect getControlTableRuntimeDialect(DatabaseType databaseType) {
        // SQLite 只允许测试控制表初始化使用，不能进入生产 dialect registry。
        if (databaseType == DatabaseType.SQLITE) {
            return new SimpleDatabaseDialect(DatabaseType.SQLITE, DatabaseType.SQLITE);
        }
        return get(databaseType);
    }

    /**
     * 注册生产数据库方言。
     *
     * @param dialects 方言注册表
     * @param databaseType 数据库类型
     */
    private static void register(Map<DatabaseType, DatabaseDialect> dialects, DatabaseType databaseType) {
        register(dialects, databaseType, databaseType);
    }

    /**
     * 注册生产数据库方言，并允许运行期数据库复用兼容数据库脚本。
     *
     * @param dialects 方言注册表
     * @param databaseType 运行期数据库类型
     * @param scriptDatabaseType 脚本资源数据库类型
     */
    private static void register(Map<DatabaseType, DatabaseDialect> dialects, DatabaseType databaseType,
                                 DatabaseType scriptDatabaseType) {
        dialects.put(databaseType, new SimpleDatabaseDialect(databaseType, scriptDatabaseType));
    }

    private static final class SimpleDatabaseDialect implements DatabaseDialect {

        private final DatabaseType databaseType;
        private final DatabaseType scriptDatabaseType;

        /**
         * 创建简单脚本路径方言。
         *
         * @param databaseType 数据库类型
         * @param scriptDatabaseType 脚本资源数据库类型
         */
        private SimpleDatabaseDialect(DatabaseType databaseType, DatabaseType scriptDatabaseType) {
            this.databaseType = databaseType;
            this.scriptDatabaseType = scriptDatabaseType;
        }

        @Override
        public DatabaseType getType() {
            return databaseType;
        }

        @Override
        public String getControlScriptPath() {
            return "sql/control/" + scriptDatabaseType.name() + ".sql";
        }

        @Override
        public String getTargetInitScriptPath() {
            return "sql/init/" + scriptDatabaseType.name() + ".sql";
        }

        @Override
        public String getTargetUpgradeScriptPath(String namespace) {
            return "sql/upgrade/" + namespace + "/" + scriptDatabaseType.name() + ".sql";
        }

        @Override
        public boolean tableExists(Connection connection, String tableName) throws SQLException {
            String safeTableName = safeIdentifier(tableName);
            if (databaseType == DatabaseType.GBASE) {
                String sql = "SELECT COUNT(1) FROM systables WHERE tabtype = 'T' "
                        + "AND lower(tabname) = lower(?)";
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setString(1, safeTableName);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        return resultSet.next() && resultSet.getInt(1) > 0;
                    }
                }
            }
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = connection.getCatalog();
            String schema = getMetadataSchema(connection);
            for (String candidate : identifierCandidates(safeTableName)) {
                try (ResultSet resultSet = metaData.getTables(
                        catalog, schema, candidate, new String[] {"TABLE"})) {
                    if (resultSet.next()) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public boolean indexExists(Connection connection, String tableName, String indexName)
                throws SQLException {
            String safeTableName = safeIdentifier(tableName);
            String safeIndexName = safeIdentifier(indexName);
            if (databaseType == DatabaseType.GBASE) {
                try (PreparedStatement statement = connection.prepareStatement(
                        indexExistsSql(safeTableName, safeIndexName));
                        ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next() && resultSet.getInt(1) > 0;
                }
            }
            DatabaseMetaData metaData = connection.getMetaData();
            String catalog = connection.getCatalog();
            String schema = getMetadataSchema(connection);
            for (String candidate : identifierCandidates(safeTableName)) {
                try (ResultSet resultSet = metaData.getIndexInfo(
                        catalog, schema, candidate, false, false)) {
                    while (resultSet.next()) {
                        if (safeIndexName.equalsIgnoreCase(resultSet.getString("INDEX_NAME"))) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * 生成索引存在性查询 SQL。
         *
         * @param tableName 表名
         * @param indexName 索引名
         * @return 存在性查询 SQL
         */
        @Override
        public String indexExistsSql(String tableName, String indexName) {
            String table = escapeSqlLiteral(safeIdentifier(tableName));
            String index = escapeSqlLiteral(safeIdentifier(indexName));
            switch (databaseType) {
                case MYSQL:
                    return "SELECT COUNT(1) FROM information_schema.statistics WHERE table_schema = database() "
                            + "AND table_name = '" + table + "' AND index_name = '" + index + "'";
                case GBASE:
                    return "SELECT COUNT(1) FROM sysindexes i, systables t WHERE i.tabid = t.tabid "
                            + "AND lower(t.tabname) = lower('" + table + "') "
                            + "AND lower(i.idxname) = lower('" + index + "')";
                case SQLSERVER:
                    return "SELECT COUNT(1) FROM sys.indexes i JOIN sys.objects o ON i.object_id = o.object_id "
                            + "WHERE o.name = '" + table + "' AND i.name = '" + index + "'";
                case ORACLE:
                case DM:
                case OSCAR:
                    return "SELECT COUNT(1) FROM user_indexes WHERE table_name = UPPER('" + table + "') "
                            + "AND index_name = UPPER('" + index + "')";
                case KINGBASE:
                    return "SELECT COUNT(1) FROM pg_indexes WHERE schemaname = current_schema() "
                            + "AND lower(tablename) = lower('" + table + "') "
                            + "AND lower(indexname) = lower('" + index + "')";
                case POSTGRESQL:
                case VASTBASE:
                    return "SELECT COUNT(1) FROM pg_indexes WHERE lower(tablename) = lower('" + table + "') "
                            + "AND lower(indexname) = lower('" + index + "')";
                case SQLITE:
                    return "SELECT COUNT(1) FROM sqlite_master WHERE type = 'index' AND tbl_name = '" + table
                            + "' AND name = '" + index + "'";
                default:
                    throw new UnsupportedDatabaseException("不支持的数据库方言: " + databaseType);
            }
        }

        @Override
        public String dropIndexSql(String tableName, String indexName) {
            String table = safeIdentifier(tableName);
            String index = safeIdentifier(indexName);
            if (databaseType == DatabaseType.MYSQL || databaseType == DatabaseType.SQLSERVER) {
                return "DROP INDEX " + index + " ON " + table;
            }
            return "DROP INDEX " + index;
        }

        @Override
        public String createIndexSql(String tableName, String indexName, boolean unique, List<String> columns) {
            if (Objects.isNull(columns) || columns.isEmpty()) {
                throw new UnsupportedDatabaseException("索引字段为空: " + indexName);
            }
            List<String> safeColumns = new java.util.ArrayList<String>();
            for (String column : columns) {
                safeColumns.add(safeIdentifier(column));
            }
            return "CREATE " + (unique ? "UNIQUE " : "") + "INDEX " + safeIdentifier(indexName)
                    + " ON " + safeIdentifier(tableName) + "(" + String.join(",", safeColumns) + ")";
        }
        /**
         * 判断索引是否支持生命周期治理。
         *
         * @param unique 是否唯一索引
         * @param columns 索引字段
         * @return true 表示支持
         */
        @Override
        public boolean supportsIndexControl(boolean unique, List<String> columns) {
            // 第一阶段只处理普通非唯一索引，主键/唯一/特殊索引由 metadata 过滤层排除。
            return !unique && Objects.nonNull(columns) && !columns.isEmpty();
        }

        /**
         * 校验 DDL 标识符。
         *
         * @param identifier 标识符
         * @return 安全标识符
         */
        private String safeIdentifier(String identifier) {
            if (Objects.isNull(identifier) || !SAFE_IDENTIFIER.matcher(identifier).matches()) {
                throw new UnsupportedDatabaseException("不安全的数据库标识符: " + identifier);
            }
            return identifier;
        }

        /**
         * 转义 SQL 字面量。
         *
         * @param value 字面量
         * @return 转义后字面量
         */
        private String escapeSqlLiteral(String value) {
            return value.replace("'", "''");
        }

        /** {@inheritDoc} */
        @Override
        public String getMetadataSchema(Connection connection) throws SQLException {
            if (databaseType != DatabaseType.OSCAR && databaseType != DatabaseType.KINGBASE
                    && databaseType != DatabaseType.DM) {
                return null;
            }
            String schema = connection.getSchema();
            if (Objects.isNull(schema) || schema.trim().isEmpty()) {
                schema = connection.getMetaData().getUserName();
            }
            if (Objects.isNull(schema)) {
                return null;
            }
            String normalized = schema.trim();
            return databaseType == DatabaseType.KINGBASE
                    ? normalized.toLowerCase(Locale.ENGLISH)
                    : normalized.toUpperCase(Locale.ENGLISH);
        }

        /** 获取大小写兼容的标识符候选。 */
        private List<String> identifierCandidates(String identifier) {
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

    }
}
