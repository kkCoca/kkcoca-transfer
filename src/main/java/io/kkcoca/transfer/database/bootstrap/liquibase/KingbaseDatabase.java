package io.kkcoca.transfer.database.bootstrap.liquibase;

import liquibase.database.DatabaseConnection;
import liquibase.database.core.PostgresDatabase;
import liquibase.exception.DatabaseException;
import liquibase.statement.SqlStatement;
import liquibase.statement.core.AddColumnStatement;
import liquibase.statement.core.CreateIndexStatement;
import liquibase.statement.core.CreateTableStatement;
import liquibase.statement.core.DropIndexStatement;
import liquibase.statement.core.RawCallStatement;

import java.sql.Types;
import java.util.Locale;

/**
 * 人大金仓 KingbaseES 的 Liquibase Database 扩展。
 *
 * <p>KingbaseES 使用 PostgreSQL 兼容语法，但 JDBC 产品名为 {@code KingbaseES}，
 * Liquibase 4.27.0 不会自动选择 {@link PostgresDatabase}，从而退化为
 * UnsupportedDatabase。本扩展负责产品识别、Schema 探测、受控 DDL 生成和类型映射。
 */
public class KingbaseDatabase extends PostgresDatabase implements LimitedDdlDatabase {

    public static final String SHORT_NAME = "kingbase";
    public static final String PRODUCT_NAME_PREFIX = "kingbase";
    public static final String DRIVER_CLASS_NAME = "com.kingbase8.Driver";

    @Override
    public String getShortName() {
        return SHORT_NAME;
    }

    @Override
    protected String getDefaultDatabaseProductName() {
        return "KingbaseES";
    }

    @Override
    public Integer getDefaultPort() {
        return 54321;
    }

    @Override
    public int getPriority() {
        return super.getPriority() + 1;
    }

    @Override
    public boolean isCorrectDatabaseImplementation(DatabaseConnection connection) throws DatabaseException {
        String productName = connection == null ? null : connection.getDatabaseProductName();
        return productName != null
                && productName.trim().toLowerCase(Locale.ENGLISH).startsWith(PRODUCT_NAME_PREFIX);
    }

    @Override
    public String getDefaultDriver(String url) {
        if (url == null) {
            return null;
        }
        String normalized = url.trim().toLowerCase(Locale.ENGLISH);
        if (normalized.startsWith("jdbc:kingbase8:") || normalized.startsWith("jdbc:kingbase:")) {
            return DRIVER_CLASS_NAME;
        }
        return null;
    }

    @Override
    protected SqlStatement getConnectionSchemaNameCallStatement() {
        return new RawCallStatement("select current_schema()");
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
                return withLength("char", length, 1);
            case Types.VARCHAR:
            case Types.NVARCHAR:
                return withLength("varchar", length, 255);
            case Types.LONGVARCHAR:
            case Types.LONGNVARCHAR:
            case Types.CLOB:
            case Types.NCLOB:
                return "text";
            case Types.BINARY:
            case Types.VARBINARY:
            case Types.LONGVARBINARY:
            case Types.BLOB:
                return "bytea";
            case Types.TINYINT:
            case Types.SMALLINT:
                return "smallint";
            case Types.INTEGER:
                return "integer";
            case Types.BIGINT:
                return "bigint";
            case Types.NUMERIC:
            case Types.DECIMAL:
                return numericType(precision, scale);
            case Types.FLOAT:
            case Types.REAL:
                return "real";
            case Types.DOUBLE:
                return "double precision";
            case Types.BOOLEAN:
            case Types.BIT:
                return "boolean";
            case Types.DATE:
                return "date";
            case Types.TIME:
            case Types.TIME_WITH_TIMEZONE:
                return "time";
            case Types.TIMESTAMP:
            case Types.TIMESTAMP_WITH_TIMEZONE:
                return "timestamp";
            default:
                return withLength("varchar", length, 255);
        }
    }

    private String withLength(String typeName, Integer length, int defaultLength) {
        int actualLength = positive(length) ? length : defaultLength;
        return typeName + "(" + actualLength + ")";
    }

    private String numericType(Integer precision, Integer scale) {
        if (!positive(precision)) {
            return "numeric";
        }
        if (scale != null && scale >= 0) {
            return "numeric(" + precision + "," + scale + ")";
        }
        return "numeric(" + precision + ")";
    }

    private boolean positive(Integer value) {
        return value != null && value > 0;
    }
}
