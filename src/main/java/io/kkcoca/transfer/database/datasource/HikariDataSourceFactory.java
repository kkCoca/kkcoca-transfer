package io.kkcoca.transfer.database.datasource;

import com.zaxxer.hikari.HikariDataSource;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;
import io.kkcoca.transfer.database.dialect.DatabaseResolver;
import org.springframework.util.StringUtils;

import java.util.Objects;

/** Creates standard classpath-backed Hikari DataSources for Engine integrations. */
public class HikariDataSourceFactory {
    private final DatabaseResolver databaseResolver;

    public HikariDataSourceFactory() {
        this(new DatabaseResolver());
    }

    public HikariDataSourceFactory(DatabaseResolver databaseResolver) {
        this.databaseResolver = Objects.requireNonNull(databaseResolver, "数据库解析器不能为空");
    }

    public HikariDataSource create(DatabaseConnectionConfiguration configuration,
            int defaultMaximumPoolSize, int defaultMinimumIdle) {
        Objects.requireNonNull(configuration, "数据库连接配置不能为空");
        String jdbcUrl = DataSourceJdbcUrlCustomizer.customize(configuration.getJdbcUrl());
        HikariDataSource dataSource = new DatabaseTypeAwareHikariDataSource(
                databaseResolver.resolveJdbcUrl(configuration.getJdbcUrl()));
        dataSource.setJdbcUrl(jdbcUrl);
        dataSource.setUsername(configuration.getUsername());
        dataSource.setPassword(configuration.getPassword());
        if (StringUtils.hasText(configuration.getDriverClassName())) {
            dataSource.setDriverClassName(configuration.getDriverClassName());
        }
        HikariPoolConfigurer.apply(dataSource, configuration,
                defaultMaximumPoolSize, defaultMinimumIdle);
        return dataSource;
    }
}
