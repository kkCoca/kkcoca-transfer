package io.kkcoca.transfer.database.datasource;

import com.zaxxer.hikari.HikariConfig;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;

import java.util.Objects;

/** Common Hikari pool defaults shared by engine integrations. */
public final class HikariPoolConfigurer {
    public static final int SOURCE_MAXIMUM_POOL_SIZE = 20;
    public static final int SOURCE_MINIMUM_IDLE = 4;
    public static final int TARGET_MAXIMUM_POOL_SIZE = 20;
    public static final int TARGET_MINIMUM_IDLE = 2;
    public static final long DEFAULT_CONNECTION_TIMEOUT_MILLIS = 30000L;

    private HikariPoolConfigurer() { }

    public static void apply(HikariConfig hikariConfig, DatabaseConnectionConfiguration configuration,
            int defaultMaximumPoolSize, int defaultMinimumIdle) {
        Objects.requireNonNull(hikariConfig, "Hikari 配置不能为空");
        Objects.requireNonNull(configuration, "数据库连接配置不能为空");
        hikariConfig.setMaximumPoolSize(configuration.getMaximumPoolSize() != null
                ? configuration.getMaximumPoolSize() : defaultMaximumPoolSize);
        hikariConfig.setMinimumIdle(configuration.getMinimumIdle() != null
                ? configuration.getMinimumIdle() : defaultMinimumIdle);
        hikariConfig.setConnectionTimeout(configuration.getConnectionTimeout() != null
                ? configuration.getConnectionTimeout() : DEFAULT_CONNECTION_TIMEOUT_MILLIS);
    }
}
