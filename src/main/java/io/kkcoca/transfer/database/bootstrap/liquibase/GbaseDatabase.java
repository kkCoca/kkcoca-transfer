package io.kkcoca.transfer.database.bootstrap.liquibase;

import liquibase.database.DatabaseConnection;
import liquibase.database.core.InformixDatabase;
import liquibase.exception.DatabaseException;
import liquibase.statement.SqlStatement;
import liquibase.statement.core.AddColumnStatement;
import liquibase.statement.core.CreateIndexStatement;
import liquibase.statement.core.CreateTableStatement;
import liquibase.statement.core.DropIndexStatement;
import liquibase.structure.DatabaseObject;

import java.sql.Types;
import java.util.Locale;

/**
 * 南大通用 GBase 8s 的 Liquibase Database 扩展。
 *
 * <p>GBase 8s 使用 Informix 兼容语法，但 JDBC 产品名为 {@code GBase 8s Server}，
 * Liquibase 4.27.0 不会选择 {@link InformixDatabase}。本扩展负责产品识别、连接用户
 * Schema、受控 DDL 生成能力和物理类型映射。
 */
public class GbaseDatabase extends InformixDatabase implements LimitedDdlDatabase {

    public static final String SHORT_NAME = "gbase";
    public static final String DRIVER_CLASS_NAME = "com.gbasedbt.jdbc.Driver";

    @Override
    public String getShortName() {
        return SHORT_NAME;
    }

    @Override
    protected String getDefaultDatabaseProductName() {
        return "GBase 8s Server";
    }

    @Override
    public Integer getDefaultPort() {
        return 9088;
    }

    @Override
    public int getPriority() {
        return super.getPriority() + 1;
    }

    @Override
    public boolean isCorrectDatabaseImplementation(DatabaseConnection connection) throws DatabaseException {
        String productName = connection == null ? null : connection.getDatabaseProductName();
        return productName != null
                && productName.trim().toLowerCase(Locale.ENGLISH).startsWith("gbase");
    }

    @Override
    public String getDefaultDriver(String url) {
        if (url == null) {
            return null;
        }
        String normalized = url.trim().toLowerCase(Locale.ENGLISH);
        return normalized.startsWith("jdbc:gbasedbt-sqli:") || normalized.startsWith("jdbc:gbase:")
                ? DRIVER_CLASS_NAME : null;
    }

    @Override
    public void setConnection(DatabaseConnection connection) {
        super.setConnection(connection);
        String username = schemaUsername(connection);
        if (username != null) {
            setDefaultSchemaName(username);
        }
    }

    @Override
    protected String getConnectionSchemaName() {
        return schemaUsername(getConnection());
    }

    /**
     * GBase 结构补齐只操作当前连接数据库，DDL 不输出 catalog/schema 限定符。
     *
     * <p>Informix 方言会把三段式名称转换为 {@code database:owner.object}。GBase JDBC
     * 在当前连接下可能返回空 catalog 和非空用户 schema，父类因此生成
     * {@code :owner.object}，该语法会被 GBase 拒绝。对象元数据仍保留默认 schema，
     * 仅在 DDL 渲染时使用当前库内的物理对象名。</p>
     */
    @Override
    public String escapeObjectName(String catalogName, String schemaName, String objectName,
            Class<? extends DatabaseObject> objectType) {
        return escapeObjectName(objectName, objectType);
    }

    private String schemaUsername(DatabaseConnection connection) {
        if (connection == null || connection.getConnectionUserName() == null) {
            return null;
        }
        String username = connection.getConnectionUserName().trim();
        return username.isEmpty() ? null : username.toLowerCase(Locale.ENGLISH);
    }

    @Override
    public boolean supportsDdlStatement(SqlStatement statement) {
        return statement instanceof CreateTableStatement
                || statement instanceof AddColumnStatement
                || statement instanceof CreateIndexStatement
                || statement instanceof DropIndexStatement;
    }

    @Override
    public String renderColumnType(int jdbcType, Integer length, Integer precision, Integer scale) {
        switch (jdbcType) {
            case Types.CHAR:
            case Types.NCHAR:
                return withLength("CHAR", length, 1);
            case Types.VARCHAR:
            case Types.NVARCHAR:
                return withLength("VARCHAR", length, 255);
            case Types.LONGVARCHAR:
            case Types.LONGNVARCHAR:
            case Types.CLOB:
            case Types.NCLOB:
                return "CLOB";
            case Types.BINARY:
            case Types.VARBINARY:
            case Types.LONGVARBINARY:
            case Types.BLOB:
                return "BLOB";
            case Types.TINYINT:
                return "TINYINT";
            case Types.SMALLINT:
                return "SMALLINT";
            case Types.INTEGER:
                return "INT";
            case Types.BIGINT:
                return "BIGINT";
            case Types.NUMERIC:
            case Types.DECIMAL:
                return decimalType(precision, scale);
            case Types.FLOAT:
            case Types.REAL:
                return "SMALLFLOAT";
            case Types.DOUBLE:
                return "FLOAT";
            case Types.BOOLEAN:
            case Types.BIT:
                return "SMALLINT";
            case Types.DATE:
                return "DATE";
            case Types.TIME:
            case Types.TIME_WITH_TIMEZONE:
            case Types.TIMESTAMP:
            case Types.TIMESTAMP_WITH_TIMEZONE:
                return "TIMESTAMP";
            default:
                return withLength("VARCHAR", length, 255);
        }
    }

    private String withLength(String typeName, Integer length, int defaultLength) {
        int actualLength = positive(length) ? length : defaultLength;
        return typeName + "(" + actualLength + ")";
    }

    private String decimalType(Integer precision, Integer scale) {
        if (!positive(precision)) {
            return "DECIMAL";
        }
        if (scale != null && scale >= 0) {
            return "DECIMAL(" + precision + "," + scale + ")";
        }
        return "DECIMAL(" + precision + ")";
    }

    private boolean positive(Integer value) {
        return value != null && value > 0;
    }
}
