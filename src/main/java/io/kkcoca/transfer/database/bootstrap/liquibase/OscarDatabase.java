package io.kkcoca.transfer.database.bootstrap.liquibase;

import liquibase.database.DatabaseConnection;
import liquibase.database.core.OracleDatabase;
import liquibase.exception.DatabaseException;
import liquibase.statement.SqlStatement;
import liquibase.statement.core.AddColumnStatement;
import liquibase.statement.core.CreateIndexStatement;
import liquibase.statement.core.CreateTableStatement;
import liquibase.statement.core.DropIndexStatement;

import java.sql.Types;
import java.util.Locale;

/**
 * 神通 Oscar 数据库的 Liquibase Database 扩展。
 *
 * <p>Oscar 使用 Oracle 兼容 DDL，但 JDBC 产品名和协议不会被 Liquibase 4.27.0
 * 识别为 Oracle。本扩展负责产品识别、当前用户 Schema、受控 DDL 生成能力和类型映射。
 */
public class OscarDatabase extends OracleDatabase implements LimitedDdlDatabase {

    public static final String SHORT_NAME = "oscar";
    public static final String DRIVER_CLASS_NAME = "com.oscar.Driver";

    @Override
    public String getShortName() {
        return SHORT_NAME;
    }

    @Override
    protected String getDefaultDatabaseProductName() {
        return "OSCAR";
    }

    @Override
    public Integer getDefaultPort() {
        return 2003;
    }

    @Override
    public int getPriority() {
        return super.getPriority() + 1;
    }

    @Override
    public boolean isCorrectDatabaseImplementation(DatabaseConnection connection) throws DatabaseException {
        String productName = connection == null ? null : connection.getDatabaseProductName();
        if (productName == null) {
            return false;
        }
        String normalized = productName.trim().toLowerCase(Locale.ENGLISH);
        return normalized.contains("oscar") || normalized.contains("shentong");
    }

    @Override
    public String getDefaultDriver(String url) {
        if (url == null) {
            return null;
        }
        String normalized = url.trim().toLowerCase(Locale.ENGLISH);
        return normalized.startsWith("jdbc:oscar:") || normalized.startsWith("jdbc:shentong:")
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

    /** Oscar 默认 Schema 与连接用户一致，避免执行通用的 {@code call current_schema}。 */
    @Override
    protected String getConnectionSchemaName() {
        return schemaUsername(getConnection());
    }

    private String schemaUsername(DatabaseConnection connection) {
        if (connection == null || connection.getConnectionUserName() == null) {
            return null;
        }
        String username = connection.getConnectionUserName().trim();
        return username.isEmpty() ? null : username.toUpperCase(Locale.ENGLISH);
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
                return withLength("CHAR", length, 1);
            case Types.NCHAR:
                return withLength("NCHAR", length, 1);
            case Types.VARCHAR:
                return withLength("VARCHAR2", length, 255);
            case Types.NVARCHAR:
                return withLength("NVARCHAR2", length, 255);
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
                return "NUMBER(3)";
            case Types.SMALLINT:
                return "NUMBER(5)";
            case Types.INTEGER:
                return "NUMBER(10)";
            case Types.BIGINT:
                return "NUMBER(19)";
            case Types.NUMERIC:
            case Types.DECIMAL:
                return numericType(precision, scale);
            case Types.FLOAT:
            case Types.REAL:
                return "FLOAT";
            case Types.DOUBLE:
                return "DOUBLE PRECISION";
            case Types.BOOLEAN:
            case Types.BIT:
                return "NUMBER(1)";
            case Types.DATE:
                return "DATE";
            case Types.TIME:
            case Types.TIME_WITH_TIMEZONE:
            case Types.TIMESTAMP:
            case Types.TIMESTAMP_WITH_TIMEZONE:
                return "TIMESTAMP";
            default:
                return withLength("VARCHAR2", length, 255);
        }
    }

    private String withLength(String typeName, Integer length, int defaultLength) {
        int actualLength = positive(length) ? length : defaultLength;
        return typeName + "(" + actualLength + ")";
    }

    private String numericType(Integer precision, Integer scale) {
        if (!positive(precision)) {
            return "NUMBER";
        }
        if (scale != null && scale >= 0) {
            return "NUMBER(" + precision + "," + scale + ")";
        }
        return "NUMBER(" + precision + ")";
    }

    private boolean positive(Integer value) {
        return value != null && value > 0;
    }
}
