package io.kkcoca.transfer.database.dialect;

import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Objects;

/**
 * 数据库类型解析器。
 *
 * @author by AI.Coding
 * @date 2026-06-11
 */
public class DatabaseResolver {

    /**
     * 根据数据源解析数据库类型。
     *
     * @param dataSource 数据源
     * @return 数据库类型
     */
    public DatabaseType resolve(DataSource dataSource) {
        if (Objects.isNull(dataSource)) {
            throw new UnsupportedDatabaseException("数据源为空，无法识别数据库类型");
        }
        DatabaseType explicitType = resolveExplicitDataSourceType(dataSource);
        if (Objects.nonNull(explicitType)) {
            return explicitType;
        }
        try (Connection connection = dataSource.getConnection()) {
            return resolve(connection);
        } catch (SQLException e) {
            throw new UnsupportedDatabaseException("获取数据库连接失败，无法识别数据库类型", e);
        }
    }

    /**
     * 优先读取数据源创建时保留的原始数据库类型。
     *
     * <p>隔离驱动可能把海量 URL 和 metadata 归一化为 PostgreSQL，显式类型是此场景的可靠事实源。</p>
     *
     * @param dataSource 待解析数据源
     * @return 显式数据库类型，不支持该契约时返回 null
     */
    private DatabaseType resolveExplicitDataSourceType(DataSource dataSource) {
        if (dataSource instanceof DatabaseTypeAwareDataSource) {
            return ((DatabaseTypeAwareDataSource) dataSource).getDatabaseType();
        }
        try {
            if (dataSource.isWrapperFor(DatabaseTypeAwareDataSource.class)) {
                return dataSource.unwrap(DatabaseTypeAwareDataSource.class).getDatabaseType();
            }
            return null;
        } catch (SQLException e) {
            throw new UnsupportedDatabaseException("读取数据源显式数据库类型失败", e);
        }
    }

    /**
     * 根据当前数据库连接解析数据库类型。
     *
     * @param connection 当前数据库连接
     * @return 数据库类型
     */
    public DatabaseType resolve(Connection connection) {
        if (Objects.isNull(connection)) {
            throw new UnsupportedDatabaseException("数据库连接为空，无法识别数据库类型");
        }
        try {
            DatabaseMetaData metaData = connection.getMetaData();
            String jdbcUrl = metaData.getURL();
            String productName = metaData.getDatabaseProductName();
            // 海量可能复用 PostgreSQL JDBC 协议，必须先用产品名识别真实数据库类型。
            if (isVastbaseProductName(productName)) {
                return DatabaseType.VASTBASE;
            }
            // JDBC URL 通常比产品名更稳定，优先用于运行期识别。
            if (StringUtils.hasText(jdbcUrl)) {
                return resolveJdbcUrl(jdbcUrl);
            }
            return resolveProductName(productName);
        } catch (SQLException e) {
            throw new UnsupportedDatabaseException("获取数据库元数据失败，无法识别数据库类型", e);
        }
    }

    /**
     * 根据 JDBC URL 解析数据库类型。
     *
     * @param jdbcUrl JDBC URL
     * @return 数据库类型
     */
    public DatabaseType resolveJdbcUrl(String jdbcUrl) {
        if (!StringUtils.hasText(jdbcUrl)) {
            throw new UnsupportedDatabaseException("JDBC URL 为空，无法识别数据库类型");
        }
        String normalized = jdbcUrl.trim().toLowerCase();
        if (normalized.startsWith("jdbc:mysql:")) {
            return DatabaseType.MYSQL;
        }
        if (normalized.startsWith("jdbc:oracle:")) {
            return DatabaseType.ORACLE;
        }
        if (normalized.startsWith("jdbc:sqlserver:")) {
            return DatabaseType.SQLSERVER;
        }
        if (normalized.startsWith("jdbc:dm:")) {
            return DatabaseType.DM;
        }
        if (normalized.startsWith("jdbc:kingbase:") || normalized.startsWith("jdbc:kingbase8:")) {
            return DatabaseType.KINGBASE;
        }
        if (normalized.startsWith("jdbc:postgresql:")) {
            return DatabaseType.POSTGRESQL;
        }
        // Oscar 是神通数据库的平台命名，保留 shentong 作为历史配置兼容别名。
        if (normalized.startsWith("jdbc:oscar:") || normalized.startsWith("jdbc:shentong:")) {
            return DatabaseType.OSCAR;
        }
        // 南大通用 JDBC 驱动实际使用 jdbc:gbasedbt-sqli 等前缀，保留 jdbc:gbase 兼容历史配置。
        if (normalized.startsWith("jdbc:gbase:") || normalized.startsWith("jdbc:gbasedbt")) {
            return DatabaseType.GBASE;
        }
        if (normalized.startsWith("jdbc:vastbase:") || normalized.startsWith("jdbc:highgo:")
                || normalized.startsWith("jdbc:hgdb:")) {
            return DatabaseType.VASTBASE;
        }
        if (normalized.startsWith("jdbc:sqlite:")) {
            return DatabaseType.SQLITE;
        }
        throw new UnsupportedDatabaseException("不支持的 JDBC URL，无法识别数据库类型: " + maskJdbcUrl(jdbcUrl));
    }

    /**
     * 根据数据库产品名解析数据库类型。
     *
     * @param productName 数据库产品名
     * @return 数据库类型
     */
    public DatabaseType resolveProductName(String productName) {
        if (!StringUtils.hasText(productName)) {
            throw new UnsupportedDatabaseException("数据库产品名为空，无法识别数据库类型");
        }
        String normalized = productName.trim().toLowerCase();
        if (normalized.contains("mysql")) {
            return DatabaseType.MYSQL;
        }
        if (normalized.contains("oracle")) {
            return DatabaseType.ORACLE;
        }
        if (normalized.contains("sql server")) {
            return DatabaseType.SQLSERVER;
        }
        if (normalized.contains("kingbase")) {
            return DatabaseType.KINGBASE;
        }
        if (normalized.equals("dm") || normalized.contains("dm dbms") || normalized.contains("dameng")) {
            return DatabaseType.DM;
        }
        if (normalized.contains("postgresql")) {
            return DatabaseType.POSTGRESQL;
        }
        // Oscar 是神通数据库的平台命名，保留 shentong 作为历史 productName 兼容别名。
        if (normalized.contains("oscar") || normalized.contains("shentong")) {
            return DatabaseType.OSCAR;
        }
        if (normalized.contains("gbase")) {
            return DatabaseType.GBASE;
        }
        if (isVastbaseProductName(productName)) {
            return DatabaseType.VASTBASE;
        }
        if (normalized.contains("sqlite")) {
            return DatabaseType.SQLITE;
        }
        throw new UnsupportedDatabaseException("不支持的数据库产品名，无法识别数据库类型: " + productName);
    }

    /**
     * 判断产品名是否为海量数据库。
     *
     * @param productName 数据库产品名
     * @return true 表示海量数据库
     */
    private boolean isVastbaseProductName(String productName) {
        if (!StringUtils.hasText(productName)) {
            return false;
        }
        String normalized = productName.trim().toLowerCase();
        // 海量产品可能以 Vastbase、HighGo 或 HGDB 名称暴露 JDBC metadata。
        return normalized.contains("vastbase") || normalized.contains("highgo") || normalized.contains("hgdb");
    }

    /**
     * 脱敏 JDBC URL 中的连接参数，避免异常信息带出账号、密码或 token。
     *
     * @param jdbcUrl JDBC URL
     * @return 脱敏后的 JDBC URL
     */
    private String maskJdbcUrl(String jdbcUrl) {
        int parameterIndex = jdbcUrl.indexOf('?');
        if (parameterIndex >= 0) {
            return jdbcUrl.substring(0, parameterIndex) + "?***";
        }
        return jdbcUrl;
    }
}
