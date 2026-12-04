package io.kkcoca.transfer.database.bootstrap.supplement.execute;

import io.kkcoca.transfer.database.bootstrap.liquibase.DmDatabase;
import io.kkcoca.transfer.database.bootstrap.liquibase.GbaseDatabase;
import io.kkcoca.transfer.database.bootstrap.liquibase.KingbaseDatabase;
import io.kkcoca.transfer.database.bootstrap.liquibase.LimitedDdlDatabase;
import io.kkcoca.transfer.database.bootstrap.liquibase.OscarDatabase;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalColumn;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalIndex;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalSchema;
import io.kkcoca.transfer.database.bootstrap.supplement.model.LogicalTable;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiff;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaDiffType;
import io.kkcoca.transfer.database.bootstrap.supplement.model.SchemaSupplementResult;
import io.kkcoca.transfer.database.dialect.DatabaseType;
import liquibase.change.AddColumnConfig;
import liquibase.database.AbstractJdbcDatabase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.core.MySQLDatabase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.datatype.DataTypeFactory;
import liquibase.datatype.LiquibaseDataType;
import liquibase.sql.Sql;
import liquibase.sqlgenerator.SqlGeneratorFactory;
import liquibase.statement.ColumnConstraint;
import liquibase.statement.NotNullConstraint;
import liquibase.statement.core.AddColumnStatement;
import liquibase.statement.core.CreateIndexStatement;
import liquibase.statement.core.CreateTableStatement;
import liquibase.statement.core.DropIndexStatement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 基于 Liquibase 的结构差异应用器，负责生成安全 DDL 并执行。
 *
 * @author by AI.Coding
 * @date 2026-06-18
 */
public class LiquibaseSchemaDifferenceApplier {

    private static final Logger logger = LoggerFactory.getLogger(LiquibaseSchemaDifferenceApplier.class);

    /** 破坏性关键字黑名单。 */
    private static final List<String> DANGEROUS_TOKENS = Collections.unmodifiableList(java.util.Arrays.asList(
            " drop ", " truncate ", " rename ", " modify ", " delete ", " update ", " insert "));

    /**
     * 执行结构差异补齐。
     *
     * @param diffs 结构差异列表
     * @param targetDataSource 目标库数据源
     * @param targetDatabaseType 目标库数据库类型
     * @return 执行结果
     */
    public SchemaSupplementResult executeDifferences(List<SchemaDiff> diffs, DataSource targetDataSource,
            DatabaseType targetDatabaseType) {
        List<String> ddls = generateDdl(diffs, targetDataSource, targetDatabaseType);
        return executeDdl(targetDataSource, ddls, targetDatabaseType);
    }

    /**
     * 生成结构补齐 DDL。
     *
     * @param diffs 结构差异列表
     * @param targetDataSource 目标库数据源
     * @param targetDatabaseType 目标库数据库类型
     * @return DDL 列表
     */
    List<String> generateDdl(List<SchemaDiff> diffs, DataSource targetDataSource, DatabaseType targetDatabaseType) {
        List<String> ddls = new ArrayList<String>();
        if (CollectionUtils.isEmpty(diffs)) {
            return ddls;
        }
        if (Objects.isNull(targetDataSource)) {
            throw new IllegalStateException("目标数据源为空，无法生成结构补齐 DDL");
        }
        try (Connection connection = targetDataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            validateDatabaseImplementation(targetDatabaseType, database);
            preservePhysicalIdentifierCase(database);
            Set<String> missingTableNames = collectMissingTableNames(diffs);
            Set<String> existingIndexNames = collectExistingIndexNames(connection, diffs);
            for (SchemaDiff diff : diffs) {
                if (!diff.isSafe()) {
                    continue;
                }
                if (diff.getType() == SchemaDiffType.MISSING_TABLE) {
                    ddls.addAll(generateSql(createTableStatement(diff.getTableName(),
                            diff.getSourceTable(), database), database));
                    ddls.addAll(createTableIndexDdls(diff.getTableName(), diff.getSourceTable(), database));
                } else if (diff.getType() == SchemaDiffType.MISSING_COLUMN) {
                    ddls.addAll(generateSql(addColumnStatement(diff.getTableName(), diff.getSourceColumn(), database), database));
                } else if (diff.getType() == SchemaDiffType.MISSING_INDEX) {
                    if (missingTableNames.contains(LogicalSchema.normalizeIdentifier(diff.getTableName()))) {
                        // 缺表索引已随 MISSING_TABLE 分支按建表后顺序生成，避免重复创建。
                        continue;
                    }
                    String indexName = diff.getSourceIndex() == null ? null : diff.getSourceIndex().getName();
                    String indexKey = indexKey(diff.getTableName(), indexName);
                    if (existingIndexNames.contains(indexKey)) {
                        logger.warn("目标库已存在同名索引，跳过重复创建：{}.{}", diff.getTableName(), indexName);
                        continue;
                    }
                    ddls.addAll(generateSql(createIndexStatement(diff.getTableName(), diff.getSourceIndex()), database));
                }
            }
            return ddls;
        } catch (Exception e) {
            throw new IllegalStateException("生成结构补齐 DDL 失败", e);
        }
    }

    /** 按表收集目标库已有索引名，防止结构签名差异导致同名索引重复创建。 */
    private Set<String> collectExistingIndexNames(Connection connection, List<SchemaDiff> diffs)
            throws SQLException {
        Set<String> names = new HashSet<String>();
        DatabaseMetaData metadata = connection.getMetaData();
        Set<String> tables = new HashSet<String>();
        for (SchemaDiff diff : diffs) {
            if (diff.getType() == SchemaDiffType.MISSING_INDEX
                    && diff.getTableName() != null) {
                tables.add(diff.getTableName());
            }
        }
        for (String table : tables) {
            try (ResultSet indexes = metadata.getIndexInfo(connection.getCatalog(), connection.getSchema(),
                    table, false, false)) {
                while (indexes.next()) {
                    String name = indexes.getString("INDEX_NAME");
                    if (name != null && name.trim().length() > 0) {
                        names.add(indexKey(table, name));
                    }
                }
            }
        }
        return names;
    }

    private String indexKey(String tableName, String indexName) {
        return LogicalSchema.normalizeIdentifier(tableName) + "|"
                + LogicalSchema.normalizeIdentifier(indexName);
    }

    /**
     * 生成索引生命周期恢复阶段的建索引 DDL。
     *
     * @param targetDataSource 目标数据源
     * @param tableName 表名
     * @param index 逻辑索引
     * @return 建索引 DDL 列表
     */
    public List<String> generateCreateIndexDdl(DataSource targetDataSource, String tableName, LogicalIndex index) {
        return generateCreateIndexDdl(targetDataSource, null, tableName, index);
    }

    /**
     * 生成指定数据库类型的索引生命周期恢复 DDL，并校验国产库 Database 实现。
     *
     * @param targetDataSource 目标数据源
     * @param targetDatabaseType 目标数据库类型
     * @param tableName 表名
     * @param index 逻辑索引
     * @return 建索引 DDL 列表
     */
    public List<String> generateCreateIndexDdl(DataSource targetDataSource, DatabaseType targetDatabaseType,
            String tableName, LogicalIndex index) {
        if (Objects.isNull(targetDataSource)) {
            throw new IllegalStateException("目标数据源为空，无法生成建索引 DDL");
        }
        try (Connection connection = targetDataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            validateDatabaseImplementation(targetDatabaseType, database);
            preservePhysicalIdentifierCase(database);
            return generateSql(createIndexStatement(tableName, index), database);
        } catch (Exception e) {
            throw new IllegalStateException("生成建索引 DDL 失败", e);
        }
    }

    /**
     * 生成索引生命周期 prepare 阶段的删索引 DDL。
     *
     * @param targetDataSource 目标数据源
     * @param tableName 表名
     * @param indexName 索引名
     * @return 删索引 DDL 列表
     */
    public List<String> generateDropIndexDdl(DataSource targetDataSource, String tableName, String indexName) {
        return generateDropIndexDdl(targetDataSource, null, tableName, indexName);
    }

    /**
     * 生成指定数据库类型的索引生命周期删除 DDL，并校验国产库 Database 实现。
     *
     * @param targetDataSource 目标数据源
     * @param targetDatabaseType 目标数据库类型
     * @param tableName 表名
     * @param indexName 索引名
     * @return 删索引 DDL 列表
     */
    public List<String> generateDropIndexDdl(DataSource targetDataSource, DatabaseType targetDatabaseType,
            String tableName, String indexName) {
        if (Objects.isNull(targetDataSource)) {
            throw new IllegalStateException("目标数据源为空，无法生成删索引 DDL");
        }
        try (Connection connection = targetDataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            validateDatabaseImplementation(targetDatabaseType, database);
            preservePhysicalIdentifierCase(database);
            return generateSql(new DropIndexStatement(indexName, null, null, tableName, null), database);
        } catch (Exception e) {
            throw new IllegalStateException("生成删索引 DDL 失败", e);
        }
    }
    /**
     * 收集缺表差异中的表名。
     *
     * @param diffs 结构差异列表
     * @return 缺表名称集合
     */
    private Set<String> collectMissingTableNames(List<SchemaDiff> diffs) {
        Set<String> tableNames = new HashSet<String>();
        for (SchemaDiff diff : diffs) {
            if (diff.getType() == SchemaDiffType.MISSING_TABLE) {
                tableNames.add(LogicalSchema.normalizeIdentifier(diff.getTableName()));
            }
        }
        return tableNames;
    }

    /**
     * 为缺表补齐生成建表后的索引 DDL。
     *
     * @param targetTableName 目标库待创建物理表名
     * @param table 来源表结构
     * @param database 目标库 Liquibase 方言
     * @return 索引 DDL 列表
     */
    private List<String> createTableIndexDdls(String targetTableName, LogicalTable table, Database database) {
        List<String> ddls = new ArrayList<String>();
        for (LogicalIndex index : table.getIndexes().values()) {
            if (index.isPrimaryKey() || CollectionUtils.isEmpty(index.getColumns())) {
                continue;
            }
            // 缺表补齐必须先建表再补索引，保证现场普通/唯一索引不会丢失。
            ddls.addAll(generateSql(createIndexStatement(targetTableName, index), database));
        }
        return ddls;
    }

    /**
     * 创建 Liquibase 建表语句。
     *
     * @param targetTableName 目标库待创建物理表名
     * @param table 来源表结构
     * @param database 目标库 Liquibase 方言
     * @return Liquibase 建表语句
     */
    private CreateTableStatement createTableStatement(String targetTableName, LogicalTable table, Database database) {
        CreateTableStatement statement = new CreateTableStatement(null, null, targetTableName);
        List<LogicalColumn> columns = new ArrayList<LogicalColumn>(table.getColumns().values());
        Collections.sort(columns, Comparator.comparingInt(LogicalColumn::getOrdinalPosition));
        for (LogicalColumn column : columns) {
            LiquibaseDataType dataType = DataTypeFactory.getInstance()
                    .fromDescription(renderType(column, database), database);
            ColumnConstraint[] constraints = constraints(column, true);
            if (column.isPrimaryKey()) {
                statement.addPrimaryKeyColumn(column.getName(), dataType, defaultValue(column), null, null, constraints);
            } else {
                statement.addColumn(column.getName(), dataType, defaultValue(column), constraints);
            }
        }
        return statement;
    }

    /**
     * 保留已经由目标库元数据解析出的 MySQL 物理名称大小写。
     *
     * <p>Liquibase 4.9.1 使用 supportsMixedCaseIdentifiers 判断 MySQL 表名大小写，
     * 该值不能反映 lower_case_table_names=0 的 Linux MySQL 表名规则，会错误转为小写。
     *
     * @param database Liquibase 目标数据库
     */
    void preservePhysicalIdentifierCase(Database database) {
        if (database instanceof MySQLDatabase && database instanceof AbstractJdbcDatabase) {
            ((AbstractJdbcDatabase) database).setCaseSensitive(Boolean.TRUE);
        }
    }

    /**
     * 创建 Liquibase 新增字段语句。
     *
     * @param tableName 表名
     * @param column 来源字段结构
     * @param database 目标库 Liquibase 方言
     * @return Liquibase 新增字段语句
     */
    private AddColumnStatement addColumnStatement(String tableName, LogicalColumn column, Database database) {
        return new AddColumnStatement(null, null, tableName, column.getName(), renderType(column, database),
                defaultValue(column), constraints(column, false));
    }

    /**
     * 创建 Liquibase 索引语句。
     *
     * @param tableName 表名
     * @param index 来源索引结构
     * @return Liquibase 索引语句
     */
    private CreateIndexStatement createIndexStatement(String tableName, LogicalIndex index) {
        String indexName = StringUtils.hasText(index.getName())
                ? index.getName() : "IDX_" + LogicalSchema.normalizeIdentifier(tableName) + "_" + Math.abs(index.getSignature().hashCode());
        List<AddColumnConfig> columns = new ArrayList<AddColumnConfig>();
        for (String column : index.getColumns()) {
            AddColumnConfig config = new AddColumnConfig();
            config.setName(column);
            columns.add(config);
        }
        return new CreateIndexStatement(indexName, null, null, tableName, index.isUnique(), null,
                columns.toArray(new AddColumnConfig[0]));
    }

    /**
     * 生成 SQL 文本。
     *
     * @param statement Liquibase 语句
     * @param database 目标库 Liquibase 方言
     * @return SQL 文本列表
     */
    private List<String> generateSql(liquibase.statement.SqlStatement statement, Database database) {
        if (database instanceof LimitedDdlDatabase
                && !((LimitedDdlDatabase) database).supportsDdlStatement(statement)) {
            throw new IllegalArgumentException("数据库 " + database.getShortName()
                    + " 当前适配不支持 Liquibase Statement：" + statement.getClass().getSimpleName());
        }
        List<String> sqlList = new ArrayList<String>();
        Sql[] sqls = SqlGeneratorFactory.getInstance().generateSql(statement, database);
        for (Sql sql : sqls) {
            sqlList.add(sql.toSql());
        }
        return sqlList;
    }

    /**
     * 构建字段约束。
     *
     * @param column 字段结构
     * @param includePrimaryKeyNullability 建表时是否包含主键字段非空约束
     * @return 字段约束数组
     */
    private ColumnConstraint[] constraints(LogicalColumn column, boolean includePrimaryKeyNullability) {
        List<ColumnConstraint> constraints = new ArrayList<ColumnConstraint>();
        if (!column.isNullable() || includePrimaryKeyNullability && column.isPrimaryKey()) {
            constraints.add(new NotNullConstraint(column.getName()));
        }
        return constraints.toArray(new ColumnConstraint[0]);
    }

    /**
     * 读取默认值。
     *
     * @param column 字段结构
     * @return 默认值
     */
    private Object defaultValue(LogicalColumn column) {
        return StringUtils.hasText(column.getDefaultValue()) ? column.getDefaultValue() : null;
    }

    /**
     * 渲染字段类型。
     *
     * @param column 字段结构
     * @return 字段类型 SQL
     */
    private String renderType(LogicalColumn column, Database database) {
        if (database instanceof LimitedDdlDatabase) {
            return ((LimitedDdlDatabase) database).renderColumnType(column.getLogicalType(),
                    column.getLength(), column.getPrecision(), column.getScale());
        }
        String typeName = StringUtils.hasText(column.getOriginalTypeName())
                ? column.getOriginalTypeName().trim() : fallbackType(column.getLogicalType());
        if (typeName.contains("(")) {
            return typeName;
        }
        String normalizedType = typeName.toUpperCase(Locale.ENGLISH);
        if (isCharacterType(column.getLogicalType(), normalizedType) && positiveLength(column.getLength())) {
            return typeName + "(" + column.getLength() + ")";
        }
        if (isDecimalType(column.getLogicalType(), normalizedType) && positiveLength(column.getPrecision())) {
            if (positiveLength(column.getScale())) {
                return typeName + "(" + column.getPrecision() + "," + column.getScale() + ")";
            }
            return typeName + "(" + column.getPrecision() + ")";
        }
        return typeName;
    }

    /** 确保已完成适配的国产库不会再次静默退化为 UnsupportedDatabase。 */
    private void validateDatabaseImplementation(DatabaseType targetDatabaseType, Database database) {
        if (targetDatabaseType == DatabaseType.DM && !(database instanceof DmDatabase)) {
            throw new IllegalStateException("达梦未选择 DmDatabase，实际实现："
                    + database.getClass().getName());
        }
        if (targetDatabaseType == DatabaseType.KINGBASE && !(database instanceof KingbaseDatabase)) {
            throw new IllegalStateException("人大金仓未选择 KingbaseDatabase，实际实现："
                    + database.getClass().getName());
        }
        if (targetDatabaseType == DatabaseType.OSCAR && !(database instanceof OscarDatabase)) {
            throw new IllegalStateException("神通未选择 OscarDatabase，实际实现："
                    + database.getClass().getName());
        }
        if (targetDatabaseType == DatabaseType.GBASE && !(database instanceof GbaseDatabase)) {
            throw new IllegalStateException("南大通用未选择 GbaseDatabase，实际实现："
                    + database.getClass().getName());
        }
    }

    /**
     * 获取 JDBC 类型兜底名称。
     *
     * @param logicalType JDBC 类型
     * @return 兜底类型名
     */
    private String fallbackType(int logicalType) {
        if (logicalType == Types.INTEGER) {
            return "integer";
        }
        if (logicalType == Types.BIGINT) {
            return "bigint";
        }
        if (logicalType == Types.DECIMAL || logicalType == Types.NUMERIC) {
            return "decimal";
        }
        if (logicalType == Types.DATE) {
            return "date";
        }
        if (logicalType == Types.TIMESTAMP) {
            return "timestamp";
        }
        if (logicalType == Types.CLOB || logicalType == Types.LONGVARCHAR) {
            return "clob";
        }
        return "varchar";
    }

    /**
     * 判断是否字符类型。
     *
     * @param logicalType JDBC 类型
     * @param typeName 类型名称
     * @return true 表示字符类型
     */
    private boolean isCharacterType(int logicalType, String typeName) {
        return logicalType == Types.CHAR || logicalType == Types.VARCHAR || logicalType == Types.NCHAR
                || logicalType == Types.NVARCHAR || typeName.contains("CHAR");
    }

    /**
     * 判断是否定点数类型。
     *
     * @param logicalType JDBC 类型
     * @param typeName 类型名称
     * @return true 表示定点数类型
     */
    private boolean isDecimalType(int logicalType, String typeName) {
        return logicalType == Types.DECIMAL || logicalType == Types.NUMERIC
                || typeName.contains("NUMBER") || typeName.contains("DECIMAL") || typeName.contains("NUMERIC");
    }

    /**
     * 判断长度值是否可用于 DDL。
     *
     * @param value 长度值
     * @return true 表示可用长度
     */
    private boolean positiveLength(Integer value) {
        return java.util.Objects.nonNull(value) && value > 0 && value < 1000000;
    }

    /**
     * 执行结构补齐 DDL。
     *
     * @param dataSource 目标库数据源
     * @param ddls DDL 列表
     * @return 执行结果
     */
    protected SchemaSupplementResult executeDdl(DataSource dataSource, List<String> ddls) {
        return executeDdl(dataSource, ddls, null);
    }

    /** 执行指定数据库类型的结构补齐 DDL。 */
    private SchemaSupplementResult executeDdl(DataSource dataSource, List<String> ddls,
            DatabaseType databaseType) {
        if (Objects.isNull(dataSource)) {
            return SchemaSupplementResult.failure("目标数据源为空，无法执行结构补齐", Collections.<String>emptyList());
        }
        if (CollectionUtils.isEmpty(ddls)) {
            return SchemaSupplementResult.success(0, 0, Collections.<String>emptyList());
        }
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        List<String> unsafeDetails = new ArrayList<String>();
        int executedCount = 0;
        for (String ddl : ddls) {
            String unsafeReason = validateDdl(ddl);
            if (StringUtils.hasText(unsafeReason)) {
                unsafeDetails.add(unsafeReason + "，DDL=" + ddl);
                return new SchemaSupplementResult(false, executedCount, unsafeDetails.size(),
                        "结构补齐 DDL 未通过安全校验", unsafeDetails);
            }
            try {
                // DDL 已经过白名单校验，这里只执行新增类结构补齐语句。
                jdbcTemplate.execute(ddl);
                executedCount++;
                logger.info("结构补齐 DDL 执行成功：{}", ddl);
            } catch (Exception e) {
                if (isIgnorableDdlExecutionFailure(databaseType, ddl, e)) {
                    logger.info("结构补齐索引已由目标库等价索引覆盖，跳过重复创建：{}", ddl);
                    continue;
                }
                logger.error("结构补齐 DDL 执行失败：{}", ddl, e);
                return new SchemaSupplementResult(false, executedCount, unsafeDetails.size(),
                        "结构补齐 DDL 执行失败：" + e.getMessage(), unsafeDetails);
            }
        }
        return SchemaSupplementResult.success(executedCount, unsafeDetails.size(), unsafeDetails);
    }

    /** 判断 GBase 等价列组索引重复是否可按幂等成功处理。 */
    boolean isIgnorableDdlExecutionFailure(DatabaseType databaseType, String ddl, Throwable failure) {
        if (databaseType != DatabaseType.GBASE || !isCreateIndexDdl(ddl)) {
            return false;
        }
        Throwable current = failure;
        while (Objects.nonNull(current)) {
            if (current instanceof SQLException && ((SQLException) current).getErrorCode() == -350) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean isCreateIndexDdl(String ddl) {
        if (!StringUtils.hasText(ddl)) {
            return false;
        }
        String normalized = ddl.trim().toLowerCase(Locale.ENGLISH).replaceAll("\\s+", " ");
        return normalized.startsWith("create index ") || normalized.startsWith("create unique index ");
    }

    /**
     * 校验 DDL 是否属于安全白名单。
     *
     * @param ddl DDL 语句
     * @return 空字符串表示通过，否则返回原因
     */
    private String validateDdl(String ddl) {
        if (!StringUtils.hasText(ddl)) {
            return "DDL 为空";
        }
        String normalized = " " + ddl.trim().toLowerCase(Locale.ENGLISH).replaceAll("\\s+", " ") + " ";
        if (!isAllowedStatement(normalized)) {
            return "DDL 不在新增类白名单内";
        }
        for (String dangerousToken : DANGEROUS_TOKENS) {
            if (normalized.contains(dangerousToken)) {
                return "DDL 包含破坏性关键字：" + dangerousToken.trim();
            }
        }
        return "";
    }

    /**
     * 判断 DDL 是否为允许的新增类语句。
     *
     * @param normalized 归一化 DDL
     * @return true 表示允许执行
     */
    private boolean isAllowedStatement(String normalized) {
        return isAllowedCreateTableStatement(normalized)
                || isAllowedAddColumnStatement(normalized)
                || normalized.startsWith(" create index ")
                || normalized.startsWith(" create unique index ");
    }

    /**
     * 判断 DDL 是否为允许的建表语句。
     *
     * @param normalized 归一化 DDL
     * @return true 表示允许执行
     */
    private boolean isAllowedCreateTableStatement(String normalized) {
        if (!normalized.startsWith(" create table ")) {
            return false;
        }
        // 缺表补齐允许建表和主键，但不允许外键、check、唯一约束等写入约束类副作用。
        String withoutNamedPrimaryKey = normalized.replaceAll(
                "\\bconstraint\\s+(?:\"[^\"]+\"|[a-z0-9_.$]+)\\s+primary\\s+key\\b",
                " primary key");
        return !containsSqlToken(withoutNamedPrimaryKey, "constraint")
                && !containsSqlToken(normalized, "foreign key")
                && !containsSqlToken(normalized, "unique")
                && !containsSqlToken(normalized, "check");
    }

    /**
     * 判断 DDL 是否为新增字段语句。
     *
     * @param normalized 归一化 DDL
     * @return true 表示允许执行
     */
    private boolean isAllowedAddColumnStatement(String normalized) {
        if (!normalized.startsWith(" alter table ")) {
            return false;
        }
        int addIndex = normalized.indexOf(" add ");
        if (addIndex < 0) {
            return false;
        }
        String addClause = normalized.substring(addIndex + " add ".length()).trim();
        if (addClause.startsWith("(")) {
            addClause = addClause.substring(1).trim();
        }
        if (addClause.startsWith("column ")) {
            addClause = addClause.substring("column ".length()).trim();
        }
        // 结构补齐只允许新增字段，不允许通过 add 执行约束类变更。
        return !addClause.startsWith("constraint ")
                && !addClause.startsWith("primary key")
                && !addClause.startsWith("foreign key")
                && !addClause.startsWith("unique ")
                && !addClause.startsWith("check ")
                && !addClause.startsWith("key ")
                && !containsConstraintToken(addClause);
    }

    /**
     * 判断新增字段片段是否夹带约束类关键字。
     *
     * @param addClause 新增字段片段
     * @return true 表示包含约束类关键字
     */
    private boolean containsConstraintToken(String addClause) {
        String padded = " " + addClause + " ";
        // 防止未来绕过差异执行器时，通过单条 add column 语句追加约束定义。
        return containsSqlToken(padded, "constraint")
                || containsSqlToken(padded, "primary key")
                || containsSqlToken(padded, "foreign key")
                || containsSqlToken(padded, "unique")
                || containsSqlToken(padded, "check");
    }

    /**
     * 按 SQL token 判断是否包含目标关键字。
     *
     * @param normalized 归一化 DDL
     * @param token 目标关键字
     * @return true 表示包含目标关键字
     */
    private boolean containsSqlToken(String normalized, String token) {
        String searchable = normalized.replace('(', ' ')
                .replace(')', ' ')
                .replace(',', ' ');
        // 约束关键字可能紧贴括号或逗号，先转为空格后再做完整 token 匹配。
        return searchable.contains(" " + token + " ");
    }
}
