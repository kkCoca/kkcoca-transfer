package io.kkcoca.transfer.database.datasource;

import com.zaxxer.hikari.HikariDataSource;
import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionException;
import io.kkcoca.transfer.database.connection.DatabaseConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Objects;

/** Runtime connection manager backed by replaceable Hikari pools. */
public class RefreshableHikariConnectionManager implements DatabaseConnectionManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(RefreshableHikariConnectionManager.class);

    private final RefreshableDataSource sourceDataSource;
    private final RefreshableDataSource targetDataSource;
    private final HikariDataSourceFactory dataSourceFactory;

    public RefreshableHikariConnectionManager(RefreshableDataSource sourceDataSource,
            RefreshableDataSource targetDataSource) {
        this(sourceDataSource, targetDataSource, new HikariDataSourceFactory());
    }

    public RefreshableHikariConnectionManager(RefreshableDataSource sourceDataSource,
            RefreshableDataSource targetDataSource, HikariDataSourceFactory dataSourceFactory) {
        this.sourceDataSource = Objects.requireNonNull(sourceDataSource, "源库数据源代理不能为空");
        this.targetDataSource = Objects.requireNonNull(targetDataSource, "目标库数据源代理不能为空");
        this.dataSourceFactory = Objects.requireNonNull(dataSourceFactory, "数据源工厂不能为空");
    }

    @Override
    public synchronized void activate(DatabaseConfiguration configuration) {
        Objects.requireNonNull(configuration, "数据库配置不能为空");
        if (!configuration.isConfigured()) {
            throw new IllegalArgumentException("源库和目标库配置不能为空");
        }
        replace(configuration.getSource(), configuration.getTarget());
    }

    private void replace(DatabaseConnectionConfiguration sourceConfiguration,
            DatabaseConnectionConfiguration targetConfiguration) {
        HikariDataSource newSource = createAndTest(sourceConfiguration, true);
        HikariDataSource newTarget;
        try {
            newTarget = createAndTest(targetConfiguration, false);
        } catch (DatabaseConnectionException e) {
            closeQuietly(newSource);
            throw e;
        }
        DataSource oldSource = sourceDataSource.refresh(newSource);
        DataSource oldTarget = targetDataSource.refresh(newTarget);
        closeQuietly(oldSource);
        closeQuietly(oldTarget);
    }

    @Override
    public synchronized boolean isAvailable() {
        return sourceDataSource.hasTargetDataSource() && targetDataSource.hasTargetDataSource();
    }

    @Override
    public synchronized void clear() {
        DataSource oldSource = sourceDataSource.refresh(null);
        DataSource oldTarget = targetDataSource.refresh(null);
        closeQuietly(oldSource);
        closeQuietly(oldTarget);
    }

    private HikariDataSource createAndTest(DatabaseConnectionConfiguration configuration,
            boolean source) {
        HikariDataSource dataSource = null;
        try {
            dataSource = dataSourceFactory.create(configuration,
                    source ? HikariPoolConfigurer.SOURCE_MAXIMUM_POOL_SIZE : HikariPoolConfigurer.TARGET_MAXIMUM_POOL_SIZE,
                    source ? HikariPoolConfigurer.SOURCE_MINIMUM_IDLE : HikariPoolConfigurer.TARGET_MINIMUM_IDLE);
            try (Connection ignored = dataSource.getConnection()) {
                return dataSource;
            }
        } catch (Exception e) {
            closeQuietly(dataSource);
            String role = source ? "源库" : "目标库";
            LOGGER.error("{}数据源连接出错！数据源信息：{} {}", role,
                    configuration.getDriverClassName(), maskJdbcUrl(configuration.getJdbcUrl()));
            throw new DatabaseConnectionException(role + "数据源连接出错", e);
        }
    }

    private String maskJdbcUrl(String jdbcUrl) {
        if (!StringUtils.hasText(jdbcUrl)) return "";
        int first = jdbcUrl.indexOf(':');
        if (first < 0) return "***";
        int second = jdbcUrl.indexOf(':', first + 1);
        return second < 0 ? jdbcUrl.substring(0, first + 1) + "***"
                : jdbcUrl.substring(0, second + 1) + "***";
    }

    private void closeQuietly(DataSource dataSource) {
        if (dataSource instanceof HikariDataSource) {
            ((HikariDataSource) dataSource).close();
        }
    }
}
